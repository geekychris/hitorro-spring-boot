# ADR 0001: DMS access enforcement, password storage and the REST API v1

- Status: **Proposed**
- Ticket: HITORRO-74
- Repos: `hitorro-basedms` 4.1.0, `hitorro-spring-boot` 4.1.0 (new module `hitorro-dms-api`)

> ## Password migration: reversible by default
>
> Starting `hitorro-basedms` 4.1.0 hashes every plaintext value in `user_t.password` into `user_t.passwordHash`
> (rows that have no `{scheme}` hash yet). **The plaintext column is kept**, so rolling back to 4.0.0 still logs
> those users in. 4.1.0 itself never reads the plaintext to authenticate and never writes it.
> Erasing the plaintext (setting `password` to NULL) is a separate, **opt-in** step: set
> `dms.security.erasePlaintextPasswords=true` (system property) or `DMS_SECURITY_ERASE_PLAINTEXT_PASSWORDS=true`
> (environment). It is off by default, logs how many rows it cleared, and **cannot be undone**: after it, a rollback
> to 4.0.0 no longer logs those users in. Back the database up before turning it on.
> Decided by the operator at review (2026-12-13); this replaces the earlier "irreversible, automatic" default.
>
> **Deviation from the ticket (needs a person's confirmation before merge):** HITORRO-74 says to null the column and
> accepts "the `password` column is empty after the migration". With the default that holds only after the opt-in
> erase. To meet the acceptance as written, run once with the erase on; to make it the default, flip the default in
> `PasswordMigration`. The erase path is tested on H2, PostgreSQL and MySQL.

## Context

Four problems, one release:

1. **Plaintext passwords.** `User.password` was stored and serialised in the clear.
2. **String-built queries.** `Reference.getReferences` and a handful of other queries put caller-supplied text
   (a GUID, a name) into HQL/SQL, so a quote in a GUID changed the query. `getReferences` also ignored its `type`.
3. **Access checks in some places.** Realm rules (`realm` matches the user's realm, or the user is an admin) were
   applied in `DMSSession.getObjectFromGuid` and few other places. Queries, containers, query iterators, content reads and the file servlet did
   not check, so a user outside a realm could list, fetch or download its objects.
4. **No remote API.** Applications that are not Java had no way in.

## Decision

### Passwords

- Store only a hash in `passwordHash` (80 chars). The scheme is part of the hash string
  (`{bcrypt}...`, Spring Security's `DelegatingPasswordEncoder`), so a later change of scheme needs no schema change
  and old hashes keep verifying. bcrypt, cost 12, is the default.
- `User.getPassword()` returns null, `setPassword` hashes. `serialize()` never writes a password;
  `SerializationVersion` is 3. Version 1 and 2 streams are still read: their plaintext is hashed on the way in.
- Login checks the hash only. A legacy unprefixed hash (lowercase SHA-256 hex, the format the old client
  protocol used) is verified once and replaced by a bcrypt hash at the first successful login.
  **Assumption:** the legacy format is SHA-256 hex; I could not find a spec for it in the repo.
- `PasswordMigration` runs at every start after schema validation (`HibernateService`, and the Spring Boot
  `DMSAutoConfiguration` when it initialises the DMS itself). It has two steps:
  - **Hash (automatic, reversible).** For each row with a non-empty plaintext and no `{scheme}` hash, it stores a
    bcrypt hash of the plaintext in `passwordHash` with a compare-and-set update of that one column. The plaintext
    column is not changed. A row that already has a `{scheme}` hash is left alone. Failures leave the row as it was
    and are retried at the next start. Idempotent. `hitorro.dms.migrate-passwords=false` switches it off.
  - **Erase (opt-in, irreversible).** Only with `dms.security.erasePlaintextPasswords=true` (or the
    `DMS_SECURITY_ERASE_PLAINTEXT_PASSWORDS` environment variable, or the Spring property of the same name when the
    starter initialises the DMS). It nulls the plaintext of rows that have a `{scheme}` hash, never of a row without
    one, and logs the count.
- The entity maps the legacy column read-only (`insertable = false, updatable = false`), so no Hibernate insert or
  update writes it; only the erase step's SQL changes it. Nothing reads it except the migration, which reads it only
  to hash it.
- Rollback behaviour while the plaintext is kept: users who existed on 4.0.0 log in on 4.0.0 with the password the
  plaintext column holds. Users created on 4.1.0 have no plaintext and cannot log in on 4.0.0. A password changed on
  4.1.0 changes only the hash, so after a rollback the user's **old** password works again (and on 4.1.0 the old
  plaintext no longer works, since only the hash is checked). Turn on the erase once a rollback is no longer wanted.

### Queries

Every HQL/SQL string with a variable part uses bound parameters. A test scans the main sources for string-built
queries, and `ReferenceQueryInjectionTest` runs a quote-in-GUID case on H2, PostgreSQL and MySQL. Names that must
be inlined (table, order-by) are checked against an allow-list pattern.

### One enforcement point

`SecurityService` (`canRead`, `canWrite`, `canDelete`, `applyReadFilter`) is the only place that decides access.
`RealmSecurityService` implements the existing semantics. `OpenSecurityService` allows everything.
`DMSSecurityModel.isEnabled()` stays the switch: when it is off, nothing changes and the existing tests pass untouched.

`DMSSession` carries a `DMSPrincipal` (user, roles, effective realm). A session without a principal is anonymous
and is denied when security is on. Every read path goes through the session: by guid, by id, queries (the HQL
is rewritten to add the visibility condition, with a bound parameter), containers, query iterators,
content and the content servlet. Content is judged by the object that owns it; content nobody owns is admin-only.
A denied object looks like a missing one (null or 404), so existence does not leak.

### REST API v1: a new module in the spring-boot repo

`hitorro-dms-api`, off unless `hitorro.dms.api.enabled=true`. It adds a `SecurityFilterChain` for
`/api/v1/**` only and leaves the host application's security alone.

- Objects, versions and contents endpoints as in `openapi/dms-v1.yaml`, which is committed and checked against the
  controllers by a test.
- Authentication is an OAuth2 resource server (bearer tokens). Two kinds of token are accepted, told apart by the
  `hdms_` prefix: an OIDC JWT, validated by the host's `JwtDecoder`, and a DMS API token.
  - A JWT maps to a `User` by subject (`User.oidcSubject`), else by a **verified** e-mail address, and the first
    e-mail match binds the subject. Nobody is created. A user that is already bound to another subject cannot be taken over.
    A valid token for nobody known is a 403.
  - An API token is `hdms_<id>_<secret>`. Only its SHA-256 is stored, so a stolen database does not give out
    working tokens. It can expire and be revoked (`ApiTokenCommand`). The secret is 256 random bits, which is why a
    fast hash is enough here and bcrypt is not needed.
- One `DMSSession` per request, for the caller's principal with the realm security model on.
- Errors: 401 unauthenticated, 403 denied (or a valid identity with no account), 404 for an object that is unknown
  **or not visible**, with the same body. 400, 409 (version of a non-head), 416 for ranges.
- Content is streamed in both directions (`Part.getInputStream()` into the store, store into the response)
  and supports one HTTP byte range.

## Alternatives considered

| Alternative | Why not |
|---|---|
| Keep passwords reversible (encrypt) | Nothing needs the plaintext. A key that can decrypt all passwords is a worse single point of failure than a hash. |
| PBKDF2 or Argon2 instead of bcrypt | All three are fine. Spring's `DelegatingPasswordEncoder` makes the choice changeable later, bcrypt needs no native code or extra library, and Argon2 would pull in Bouncy Castle. |
| Hibernate filters or row-level security in the database for realms | Hibernate filters do not apply to `session.get` or to HQL against joined entities reliably, and RLS differs across H2, PostgreSQL and MySQL. The rewrite is one small class (`HqlClauses`), tested on all three. |
| Check access in each caller (as before) | That is how paths got missed. |
| Check in the REST layer only | The Java API and the servlet would stay open. |
| Put the REST API in `hitorro-basedms` | basedms is a library with no web stack. The Spring Boot repo already carries the web and security dependencies and the auto-configuration conventions. |
| Put it in `hitorro-spring-boot-autoconfigure` | It would add web, security and springdoc to every user of the starter. A separate opt-in module keeps that cost to those who want the API. |
| Spring Data REST or a generic entity exposure | It would expose entities and their internals. Explicit DTOs keep the contract small and stable. |
| Session cookies or HTTP Basic for the API | Bearer tokens suit machine clients, and cookies bring CSRF. |
| 403 for objects the caller cannot see | It confirms the object exists. 404 is used instead. |
| Roll our own JWT validation | Spring Security's resource server does it. The host supplies `JwtDecoder` (issuer or JWK set URI properties). |

## Consequences

- Deploying 4.1.0 is reversible until someone opts in to the erase. Back up before opting in, and plan for users whose
  login was by legacy hash (see Passwords).
- **Behaviour change for callers:** `User.getPassword()` returns null in 4.1.0, even when the legacy column still holds
  a value. It is deprecated and has no replacement because none is safe; use `User.checkPassword`,
  `BaseUserAuthMethod` or `PasswordHasher`.
- The security-off path is unchanged: no filter is added, no principal is needed.
- The API needs a `JwtDecoder` bean for OIDC (for example by setting
  `spring.security.oauth2.resourceserver.jwt.issuer-uri`). Without one only API tokens work.
- `DMSQueryIterator` now buffers the guids of a query up front, so very large iterations hold their guid list in memory.

## Known limits and release checklist

- **Release order.** 1) Release `hitorro-basedms` 4.1.0 to hitorro-maven. 2) Then release `hitorro-spring-boot` 4.1.0,
  which depends on it and cannot build in CI (or the SDLC sandbox) until it exists. 3) Then update consumers. Released
  versions are never overwritten. Deploy with the erase off; turn it on only after the release has proved itself.
- **Rollback.** Before the erase: deploy 4.0.0 again; pre-4.1.0 users log in with their plaintext (see Passwords for
  users created or changed on 4.1.0). Serialised `User` streams written by 4.1.0 are version 3, which 4.0.0 cannot read.
  After the erase: restore the database backup taken before turning it on.
- **Legacy hash format (to confirm before release).** Users who have only a legacy `passwordHash` (no plaintext) can
  log in only if that hash is lowercase SHA-256 hex. Check one real production value; if it differs, those users need a
  password reset.
- **Single issuer.** `User.oidcSubject` is not scoped to an issuer, so two identity providers issuing the same `sub`
  would collide. Phase 1 supports one issuer. Multi-IdP support needs an `(issuer, subject)` pair.
- **Token rights.** An API token carries all rights of its owner; there are no scopes in phase 1.
- **Test matrix.** The PostgreSQL and MySQL Testcontainers classes skip when Docker is absent (Jenkins and the SDLC
  sandbox have none), so they must be run on a Docker host before merge; a skip is not a pass. Run on a Mac with Docker
  on 2026-12-13: basedms 339 tests (H2 215, PostgreSQL 62, MySQL 62), 0 failed, 12 skipped (the `@Disabled` JVS
  converter tests, not Docker); spring-boot autoconfigure 31 and `hitorro-dms-api` 32 (including
  `DmsApiIntegrationPostgresTest` 8/8), 0 failed, 0 skipped. With Rancher Desktop, Testcontainers needs
  `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`, or Ryuk cannot mount the socket and every container
  test is silently skipped.

- **Plaintext lingers until the erase is turned on.** That is the operator's decision (rollback safety over erasing
  at once). Until then a database dump still holds the pre-4.1.0 plaintext passwords. `MigratePasswordsCommand` runs
  both steps by hand (the erase only when the setting is on).

## Release notes (4.1.0)

- **Passwords are hashed at startup; the plaintext is kept by default.** The first start hashes each legacy plaintext
  password into `passwordHash` and leaves `user_t.password` as it is, so a rollback to 4.0.0 still works. Set
  `dms.security.erasePlaintextPasswords=true` (or `DMS_SECURITY_ERASE_PLAINTEXT_PASSWORDS=true`) to erase the
  plaintext; that step is irreversible and logs how many rows it cleared. Back up before turning it on.
- **Breaking behaviour:** `User.getPassword()` now always returns `null` (4.0.0 returned the plaintext) and
  `User.setPassword(String)` hashes the value into `passwordHash`. Code that read or compared the plaintext must use
  `User.checkPassword`, `BaseUserAuthMethod` or `PasswordHasher`.
- 4.1.0 never writes the plaintext column: users created or passwords changed on 4.1.0 exist only as hashes.
- User serialization is version 3 (no plaintext); v3 streams are readable only by 4.1.0+, v1/v2 still load.
- `DMSSession` gains `setPrincipal/getPrincipal/getSecurityService`; with security off nothing changes.

## Addendum: stable operationIds (HITORRO-86)

Every REST endpoint sets an explicit `@Operation(operationId = "...")`, resource-first camelCase and unique across the
API (`listObjectAcl`, `createLabel`). springdoc's inferred ids are numbered per method name and shift when a controller
is added, which breaks generated clients. `OperationIdsTest` enforces it; renaming an id is a breaking change. The
renames are listed in the README.

## Addendum: site single sign-on and first-sign-in provisioning (HITORRO-103)

The API can verify the site's identity provider on its own and create users on first sign-in. All of it is off by
default (`hitorro.dms.api.oidc.*`):

- `issuer-uri` (e.g. `https://auth.hitorro.com`): when set and the host declares no `JwtDecoder`, the API builds one
  from the issuer's discovery document (signature by the issuer's JWKS, `iss`, `exp`/`nbf`). `audience` (the client id,
  `dms`) must be among the token's `aud`; it is required: an issuer without an audience fails at start-up, so an ID
  token the provider made for another application (LabelHive, the questionnaire) never signs in here.
  `backchannel-url` (optional) is where the server reads discovery and the JWKS when it cannot reach the issuer URL
  itself (Belmont's proxy on its LAN port 8443); the document must name the issuer, and tokens are checked against it.
- Mapping: by `sub` first; else by a verified e-mail address, which binds the subject to that user (never rebinding a
  user bound to another subject). cloud-stack Access sends no `email_verified`: its addresses are set by site admins,
  not by the people, so a site sets `trust-email: true`. Without it an unverified address is ignored.
- `provisioning.enabled`: a person the DMS does not know gets a user keyed by `sub` (name from `preferred_username`,
  else the e-mail local part, suffixed `-2`, `-3` on a clash) with `provisioning.default-roles` (default `user`). The
  address is stored only when verified; a verified address that already belongs to a user is refused, not duplicated
  or rebound. Turn it on only for an issuer that gives this audience's tokens to people granted the app (cloud-stack
  Access: no grant, no token).
- Admin: `provisioning.admin-roles` (values of `roles-claim`, default `roles`; cloud-stack Access puts the person's
  role in the app there, `admin` for site admins) and `provisioning.admin-emails` (verified addresses only). Roles are
  only ever added at sign-in, never removed: taking admin away is done in the DMS.
- Sessions: `POST /api/v1/session` exchanges a verified JWT for an `hdms_` token named `web sign-in` that expires after
  `session-ttl` (default 8 h), and returns who the user is. Only a JWT can call it (an API token gets 403). `DELETE`
  revokes the presented session token and refuses any other credential. The person's ended web sessions are deleted
  at their next sign-in. The web UI needs this because the site's ID tokens last five minutes, there are no refresh
  tokens and the provider cannot be framed for a silent renew.
- API tokens (`hdms_`) are untouched. One issuer only: `oidcSubject` is not issuer-scoped (a second site such as
  Orlando is a separate deployment with its own issuer).

## Out of scope (later)

Per-object ACLs, labels, check-out, folders as a tree and renditions in the API.
