# ADR 0001: DMS access enforcement, password storage and the REST API v1

- Status: **Proposed**
- Ticket: HITORRO-74
- Repos: `hitorro-basedms` 4.1.0, `hitorro-spring-boot` 4.1.0 (new module `hitorro-dms-api`)

> ## WARNING: back up the database before you deploy 4.1.0
>
> Starting `hitorro-basedms` 4.1.0 runs a one-way migration. It hashes every plaintext value in `user_t.password`
> into `user_t.passwordHash` and then **sets `password` to NULL**. The plaintext cannot be restored, and 4.0.x
> cannot read the new hashes. **Take a full backup of the DMS database first.** A rollback to 4.0.x means restoring
> that backup. Rows that cannot be migrated keep their plaintext and are reported in the log (see
> `MigratePasswordsCommand`, or set `hitorro.dms.migrate-passwords=false` to run the migration yourself later).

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
- A one-way migration (`PasswordMigration`) runs at startup after schema validation, per row in its own
  transaction, and is idempotent.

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

- Deploying needs a database backup and a plan for users whose login was by legacy hash (see Passwords).
- Users of the old `User.getPassword()` get null. It is deprecated and has no replacement because none is safe.
- The security-off path is unchanged: no filter is added, no principal is needed.
- The API needs a `JwtDecoder` bean for OIDC (for example by setting
  `spring.security.oauth2.resourceserver.jwt.issuer-uri`). Without one only API tokens work.
- `DMSQueryIterator` now buffers the guids of a query up front, so very large iterations hold their guid list in memory.
- 4.1.0 of basedms must be released to the Maven repository before the spring-boot module can build in CI.

## Known limits and release checklist

- **Release order.** Release `hitorro-basedms` 4.1.0 to hitorro-maven first. `hitorro-spring-boot` 4.1.0 depends on it
  and cannot build in CI until it exists. Released versions are never overwritten.
- **Back up first.** The password migration is one-way. Rolling back to 4.0.0 leaves migrated users unable to log in
  until their passwords are reset. Restore the backup to roll back the data.
- **Legacy hash format (to confirm before release).** Users who have only a legacy `passwordHash` (no plaintext) can
  log in only if that hash is lowercase SHA-256 hex. Check one real production value; if it differs, those users need a
  password reset.
- **Single issuer.** `User.oidcSubject` is not scoped to an issuer, so two identity providers issuing the same `sub`
  would collide. Phase 1 supports one issuer. Multi-IdP support needs an `(issuer, subject)` pair.
- **Token rights.** An API token carries all rights of its owner; there are no scopes in phase 1.
- **Test matrix.** The PostgreSQL and MySQL Testcontainers classes skip when Docker is absent. They must be run on a
  Docker host (CI or the operator session) before merge; a skip is not a pass. `DmsApiIntegrationPostgresTest` repeats the REST end-to-end tests on PostgreSQL (also skipped without Docker); the rest of the REST tests run on H2.

- **Automatic migration is the default.** It is a deliberate choice for phase 1 (plaintext must not linger); operators
  who want to control the timing set `hitorro.dms.migrate-passwords=false`, back up, then run `MigratePasswordsCommand`.
  A person should confirm this default at merge.

## Release notes (4.1.0)

- **Breaking behaviour:** `User.getPassword()` now always returns `null` and `User.setPassword(String)` hashes the value
  into `passwordHash`. Code that read or compared the plaintext must use `BaseUserAuthMethod`/`PasswordHasher`.
- User serialization is version 3 (no plaintext); v3 streams are readable only by 4.1.0+, v1/v2 still load.
- `DMSSession` gains `setPrincipal/getPrincipal/getSecurityService`; with security off nothing changes.

## Out of scope (later)

Per-object ACLs, labels, check-out, folders as a tree and renditions in the API.
