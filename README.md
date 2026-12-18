<p align="center">
  <img src="assets/logo.png" alt="Hitorro Spring Boot logo" width="180">
</p>

# Hitorro Spring Boot Integration

Spring Boot integration for the Hitorro framework, enabling seamless use of Hitorro's services, properties, command framework, and DMS in Spring Boot applications.

## Features

- **Service Auto-Configuration**: Automatic initialization of Hitorro services with Spring lifecycle management
- **Property Integration**: Use Hitorro properties via Spring's `@Value` and `Environment`
- **REST Endpoints**: Expose Hitorro commands as REST APIs
- **Multiple CLI Options**: Telnet/SSH, Spring Shell, and Actuator endpoints
- **DMS Integration**: Preserve Hitorro's DMSSession and unified ID system
- **Transaction Management**: Bridge Hitorro and Spring transactions
- **Structured Logging**: Config-driven structured logging with Kafka integration (see [STRUCTURED_LOGGING.md](STRUCTURED_LOGGING.md))

## Quick Start

### Maven Dependency

Add the starter to your `pom.xml`:

```xml
<dependency>
    <groupId>com.hitorro</groupId>
    <artifactId>hitorro-spring-boot-starter</artifactId>
    <version>4.0.0</version>
</dependency>
```

### Enable Hitorro

Add `@EnableHitorro` to your Spring Boot application (coming soon, or just include the starter):

```java
@SpringBootApplication
public class MyApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }
}
```

### Configuration

Configure Hitorro in `application.yml`:

```yaml
hitorro:
  enabled: true
  
  # Service configuration
  services:
    enabled: true
    startup-scripts: ${HT_BIN}/scripts/startup.scr
    db-init: false
  
  # DMS configuration
  dms:
    enabled: true
    session-scope: request  # request, session, or prototype
    transaction-mode: spring-managed  # or hitorro-native
  
  # Command REST endpoints
  commands:
    rest:
      enabled: true
      base-path: /api/commands
  
  # CLI configuration
  cli:
    native-enabled: true
    telnet-port: 9000
    ssh-port: 9022
    spring-shell-enabled: true
    actuator-enabled: true
```

## Usage Examples

### Accessing Hitorro Services

Inject Hitorro services into your Spring beans:

```java
@Service
public class MyService {
    
    @Autowired
    private HitorroServiceFactory serviceFactory;
    
    public void useHitorroService() {
        // Get service by class
        BasicService basicService = serviceFactory.getService(BasicService.class);
        
        // Get service by name
        Object service = serviceFactory.getService("basic");
        
        // Check if service is available
        boolean available = serviceFactory.isServiceAvailable(BasicService.class);
    }
}
```

### Using Hitorro Properties

Access Hitorro properties via Spring:

```java
@Component
public class MyComponent {
    
    @Value("${my.hitorro.property}")
    private String hitorroProperty;
    
    @Autowired
    private Environment environment;
    
    public void accessProperty() {
        String value = environment.getProperty("my.hitorro.property");
    }
}
```

### Executing Commands via REST

```bash
# Execute a command
curl -X POST http://localhost:8080/api/commands/execute \
  -H "Content-Type: application/json" \
  -d '{"command": "help"}'

# List available commands
curl http://localhost:8080/api/commands/list
```

### Using DMS (Document Management System)

```java
@Service
public class DocumentService {
    
    @Autowired
    private DMSSessionFactory dmsSessionFactory;
    
    @Transactional
    public void workWithDMS() {
        // DMS session is automatically managed
        // Unified ID system is preserved
        // Transactions are integrated with Spring
        
        // TODO: Actual DMS usage will be documented once
        // hitorro-basedms API is integrated
    }
}
```

### CLI Access Methods

#### 1. Native Hitorro CLI (Telnet/SSH)

```bash
# Via telnet
telnet localhost 9000

# Via SSH
ssh -p 9022 localhost
```

#### 2. Spring Shell (when enabled)

Start your application and use the interactive shell:

```bash
java -jar myapp.jar
shell:> hitorro help
shell:> hitorro execute "env.services"
```

#### 3. Actuator Endpoint

```bash
# Execute command via HTTP
curl http://localhost:8080/actuator/hitorro/command?cmd=help

# List commands
curl http://localhost:8080/actuator/hitorro/commands
```

## Architecture

### Integration Approach

This integration uses a **Bridge Module Pattern**:

1. **Core Modules Unchanged**: All Hitorro modules remain Spring-agnostic
2. **Thin Adapter Layer**: `hitorro-spring-boot-autoconfigure` provides Spring integration
3. **Opt-in Usage**: Applications choose to use Spring Boot or standalone Hitorro

### Component Structure

```
hitorro-spring-boot/
├── hitorro-spring-boot-autoconfigure/
│   ├── service/          # Service lifecycle integration
│   ├── properties/       # Property source bridging
│   ├── web/             # REST endpoint adapters
│   ├── cli/             # CLI integration (3 modes)
│   └── dms/             # DMS and transaction management
└── hitorro-spring-boot-starter/
    └── Dependency aggregator
```

## Advanced Configuration

### Custom Service Initialization

```java
@Configuration
public class CustomHitorroConfig {
    
    @Bean
    public ServiceContextManager customServiceContext() {
        ServiceContextManager manager = new ServiceContextManager(false);
        // Add custom service initialization logic
        return manager;
    }
}
```

### Transaction Management

Choose between Spring-managed and Hitorro-native transactions:

```yaml
hitorro:
  dms:
    transaction-mode: spring-managed  # Use Spring's @Transactional
    # or
    transaction-mode: hitorro-native  # Use Hitorro's transaction semantics
```

### Selective Feature Enablement

Disable features you don't need:

```yaml
hitorro:
  services:
    enabled: true
  dms:
    enabled: false  # Disable DMS integration
  commands:
    rest:
      enabled: false  # Disable REST endpoints
  cli:
    native-enabled: false  # Disable native CLI
    spring-shell-enabled: true  # Keep Spring Shell
```

## Adding Structured Loggers

For detailed instructions on adding new structured loggers to this project:

- 📘 [STRUCTURED_LOGGING_INTEGRATION.md](STRUCTURED_LOGGING_INTEGRATION.md) - Complete integration guide
- 🛠️ [scripts/README.md](scripts/README.md) - Automation scripts
- 📖 [STRUCTURED_LOGGING.md](STRUCTURED_LOGGING.md) - Comprehensive documentation

### Quick Start

```bash
# Generate and configure a new logger
./scripts/add-logger.sh your_config_name

# Copy and configure generated logger
./scripts/copy-logger.sh YourLoggerName
```

## Migration Guide

### From Standalone Hitorro to Spring Boot

1. **Add the starter dependency** to your `pom.xml`
2. **Convert your main class** to use `@SpringBootApplication`
3. **Configure Hitorro** in `application.yml`
4. **Inject services** instead of accessing via `ServiceContext.getSC()`
5. **Use Spring transactions** instead of manual transaction management

Example before:

```java
public class MyApp {
    public static void main(String[] args) {
        ServiceContext sc = ServiceContext.getSC();
        sc.addModule("com.example.MyService");
        sc.init();
        
        BasicService service = (BasicService) sc.getInitializedModule(BasicService.class);
    }
}
```

Example after:

```java
@SpringBootApplication
public class MyApp {
    public static void main(String[] args) {
        SpringApplication.run(MyApp.class, args);
    }
}

@Service
public class MyBusinessLogic {
    @Autowired
    private HitorroServiceFactory serviceFactory;
    
    public void doWork() {
        BasicService service = serviceFactory.getService(BasicService.class);
    }
}
```

## Requirements

- Java 21+
- Spring Boot 4.1+ (Spring Framework 7). Starter 3.1.0 is the first Boot 4 release; use 1.0.0 for Boot 3.
  Starter 4.0.0 is HiTorro 4.0.0 (Jackson 3).
- Spring AI 2.0.x (optional, for the Ollama AI service; starter `spring-ai-starter-model-ollama`)
- Hitorro 4.0.0 (starter 4.0.0) or 3.0.x (starter 3.1.0)
- Maven 3.8+

### JSON on Spring Boot 4

Spring Boot 4 and HiTorro 4.0.0 both use Jackson 3 (`tools.jackson`), so HTTP JSON goes through
Boot's own auto-configured `JsonMapper` (no Jackson 2 bridge any more). To keep the JSON format
HiTorro applications had with Jackson 2 (starter 3.1.0 used `spring-boot-jackson2`), the starter
sets these defaults at the lowest precedence (set any of them yourself to override it):

| Property | Default | Why |
|---|---|---|
| `spring.jackson.use-jackson2-defaults` | `true` | Jackson 2's defaults plus the ones Boot used for Jackson 2: properties in declaration order, ISO dates, unknown properties ignored, ... |
| `spring.jackson.factory.constraints.read.max-nesting-depth` | `1000` | Jackson 2.18's limit (Jackson 3: 500) |
| `spring.jackson.factory.constraints.write.max-nesting-depth` | `1000` | same |
| `spring.jackson.factory.constraints.read.max-string-length` | `20000000` | Jackson 2.18's limit (Jackson 3: 100,000,000) |
| `management.endpoints.jackson.isolated-json-mapper` | `false` | Boot 4's isolated actuator mapper is plain Jackson 3 (sorted keys); the starter's Jackson 2-format endpoint mapper replaces it |

`HitorroJacksonAutoConfiguration` adds the factory-level Jackson 2 defaults (no property exists for
them) and hitorro-core's `Jackson2JdkModule` (JDK types as in Jackson 2.18: `Locale` as `fr_CA`,
not `fr-CA`; `Month` as `NOVEMBER`, not `10`). `HitorroEndpointJacksonAutoConfiguration` gives the
actuator (health, info, metrics, ...) the JSON of Boot's former Jackson 2 endpoint mapper (declaration
order, ISO dates, NON_NULL).
`Jackson2RestGoldenTest` checks that the starter's REST responses are byte-identical to 3.1.0's.

## Building from Source

```bash
git clone https://github.com/geekychris/hitorro-spring-boot.git
cd hitorro-spring-boot
mvn clean install
```

## DMS API operationIds (breaking for generated clients)

`hitorro-dms-api/openapi/dms-v1.yaml` now has an explicit, stable `operationId` on every operation, named
resource-first. Before, springdoc derived them from method names and numbered repeats (`create_3`, `list_4`), so adding
a controller renamed existing operations. HTTP paths, verbs and payloads are unchanged.

**Clients generated from 4.2.0 or 4.3.0 must regenerate once (this ships as 4.4.0).** From now on the ids are a stable contract: a new
endpoint must set `@Operation(operationId = "...")` (`OperationIdsTest` fails otherwise) and renaming one is a breaking
change.

| Endpoint (under `/api/v1`) | Old operationId (4.3.0) | New operationId |
|---|---|---|
| `GET /acls` | `templates` | `listAcls` |
| `POST /acls` | `create_4` | `createAcl` |
| `POST /assemblies` | `create_3` | `createAssembly` |
| `GET /assemblies/{a}/diff/{b}` | `diff` | `diffAssemblies` |
| `GET /assemblies/{id}` | `get_2` | `getAssembly` |
| `POST /assemblies/{id}/render` | `render` | `renderAssembly` |
| `GET /contents/{id}` | `download` | `downloadContent` |
| `GET /contents/{id}/renditions/{format}` | `rendition` | `getContentRendition` |
| `GET /folders` | `byPath` | `getFolderByPath` |
| `POST /folders` | `create_2` | `createFolder` |
| `GET /folders/{guid}/children` | `children` | `listFolderChildren` |
| `GET /objects` | `list` | `listObjects` |
| `POST /objects` | `create` | `createObject` |
| `DELETE /objects/{guid}` | `delete` | `deleteObject` |
| `GET /objects/{guid}` | `get_1` | `getObject` |
| `PATCH /objects/{guid}` | `patch` | `patchObject` |
| `GET /objects/{guid}/acl` | `get` | `getObjectAcl` |
| `PUT /objects/{guid}/acl` | `set` | `setObjectAcl` |
| `GET /objects/{guid}/audit` | `list_5` | `listAudit` |
| `DELETE /objects/{guid}/children` | `remove_1` | `removeChild` |
| `GET /objects/{guid}/children` | `list_3` | `listChildren` |
| `POST /objects/{guid}/children` | `add` | `addChild` |
| `GET /objects/{guid}/contents` | `list_2` | `listObjectContents` |
| `POST /objects/{guid}/contents` | `upload` | `uploadObjectContent` |
| `GET /objects/{guid}/labels` | `list_4` | `listLabels` |
| `DELETE /objects/{guid}/labels/{label}` | `remove` | `removeLabel` |
| `PUT /objects/{guid}/labels/{label}` | `assign` | `assignLabel` |
| `POST /objects/{guid}/lifecycle/demote` | `demote` | `demoteObject` |
| `POST /objects/{guid}/lifecycle/promote` | `promote` | `promoteObject` |
| `POST /objects/{guid}/link` | `link` | `linkObject` |
| `POST /objects/{guid}/move` | `move` | `moveObject` |
| `GET /objects/{guid}/structure` | `structure` | `getStructure` |
| `POST /objects/{guid}/unlink` | `unlink` | `unlinkObject` |
| `GET /objects/{guid}/versions` | `list_1` | `listObjectVersions` |
| `POST /objects/{guid}/versions` | `create_1` | `createObjectVersion` |
| `POST /objects/{guid}/versions/break-lock` | `breakLock` | `breakObjectLock` |
| `POST /objects/{guid}/versions/cancel-checkout` | `cancelCheckout` | `cancelObjectCheckout` |
| `POST /objects/{guid}/versions/checkin` | `checkinWithContent` | `checkinObject` |
| `POST /objects/{guid}/versions/checkout` | `checkout` | `checkoutObject` |

`POST /objects/{guid}/versions/checkin` has a JSON and a multipart variant. springdoc merges them into one operation
and the spec shows the JSON one, `checkinObject` (the old spec showed it as `checkinWithContent`). The multipart method
declares `checkinObjectWithContent`, which does not reach the spec until the merge is fixed separately.

## Compatibility

| Hitorro Version | Spring Boot Version | Java Version |
|----------------|---------------------|--------------|
| 3.0.0          | 3.2+               | 21+          |
| 3.1.0 (HiTorro 3.0.x, Jackson 2) | 4.1+ | 21+   |
| 4.0.0 (HiTorro 4.0.0, Jackson 3) | 4.1+ | 21+   |

## Contributing

Contributions are welcome! Please see [CONTRIBUTING.md](CONTRIBUTING.md) for details.

## License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details.

## Support

- GitHub Issues: https://github.com/geekychris/hitorro-spring-boot/issues
- Documentation: https://github.com/geekychris/hitorro-spring-boot/wiki
- Hitorro Framework: https://github.com/geekychris/hitorro-all

## Roadmap

- [ ] Complete DMS integration with full DMSSession API
- [ ] Spring Data repository support for Hitorro entities
- [ ] Spring Security integration for CLI access control
- [ ] Metrics and monitoring via Micrometer
- [ ] Spring Cloud Config integration
- [ ] Kubernetes health checks and readiness probes
- [ ] GraphQL endpoint support for commands

## Acknowledgments

Built on top of the Hitorro framework by Chris Collins.

## Testing: PostgreSQL

`hitorro-dms-api`'s `DmsApiIntegrationPostgresTest` uses `TEST_DATABASE_URL` (or `DATABASE_URL_TEST`,
`postgres://user:<password>@host:port/db`) when set: a fresh database per test class, no Docker. Without it, it
starts a PostgreSQL Testcontainer; with neither it skips (`REQUIRE_TEST_DATABASE=1` makes that a failure).
`cloudstack.build.yaml` declares the `postgres` capability so the sandbox and Jenkins provide the database.

## DMS API: OpenAPI spec

The OpenAPI description of the DMS API is served at `GET <springdoc.api-docs.path>/dms-v1` (JSON; default `/v3/api-docs/dms-v1`, with
`springdoc.api-docs.path: /api-docs` it is `/api-docs/dms-v1`) and `GET <springdoc.api-docs.path>.yaml/dms-v1` (YAML).
The public-spec security chain follows that property and runs ahead of the application's own chains (order
`Ordered.HIGHEST_PRECEDENCE + 10`), matching only those URLs. There is no `/api/v1/openapi`. The spec is **public by design**: it describes the API and holds no data, and
clients need it to generate code before they have a token, so it is readable without credentials. A request that sends
a DMS API token (or OIDC JWT) as a bearer token gets the same 200. Everything under `/api/v1/**` still requires a token.

#### Single sign-on (OIDC) and first-sign-in provisioning

```yaml
hitorro.dms.api.oidc:
  issuer-uri: https://auth.hitorro.com   # builds a JwtDecoder unless the app declares one
  audience: dms                          # required with issuer-uri (the app does not start without it)
  backchannel-url: https://auth.hitorro.com:8443  # optional: where the server reads discovery/JWKS (site proxy LAN port)
  trust-email: true                      # the issuer's addresses are set by its admins (cloud-stack Access sends no email_verified)
  roles-claim: roles                     # default
  session-ttl: 8h                        # lifetime of the session token POST /api/v1/session issues (default 8h)
  provisioning:
    enabled: true                        # create a user on the first sign-in, keyed by sub (default false)
    default-roles: [user]
    admin-roles: [admin]                 # roles-claim values that also get "admin" (grant-only)
    admin-emails: [admin@example.com]    # verified addresses that also get "admin" (grant-only)
```

`POST /api/v1/session` with a verified ID token as the bearer answers 201 with an `hdms_` session token (named
`web sign-in`, expiring after `session-ttl`) and the user (`name`, `displayName`, `roles`); an API token gets 403, so a
token cannot mint another. `DELETE /api/v1/session` with that session token revokes it (400 for any other credential).
The web UI uses this because the site's ID tokens live five minutes and come without a refresh token.
See ADR 0001 (HITORRO-103 addendum). API tokens keep working unchanged.
A copy is committed as `hitorro-dms-api/openapi/dms-v1.yaml`.

`created` of a document's contents list (`GET /api/v1/objects/{guid}/contents`) is a full ISO-8601 timestamp. basedms
stores a content's creation date as a SQL DATE (day only), so the time of day is taken from the stored file's
modification time when that falls on the stored day; otherwise only the day (at midnight) is known. Storing the full
timestamp is a change in hitorro-basedms.

## DMS DataSource isolation (MySQL / MariaDB)

DMS phase 2 takes a row lock and then re-reads rows other sessions committed (branch numbers, labels, lock columns).
On MySQL's default `REPEATABLE READ` those reads are stale, so concurrent branch creation collides and check-out blocks.
Hibernate's `hibernate.connection.isolation` does not apply to a DataSource Hibernate did not create, so when the DMS is
enabled (`hitorro.dms.enabled`, the default) `DMSAutoConfiguration` registers a `BeanPostProcessor` that sets
`TRANSACTION_READ_COMMITTED` on the Spring-created `HikariDataSource` when its JDBC URL is `jdbc:mysql:` or
`jdbc:mariadb:` **and** no isolation was configured. An explicit
`spring.datasource.hikari.transaction-isolation` is never overridden; PostgreSQL and H2 are left alone (they already
default to READ COMMITTED). The change is logged once at INFO. With `hitorro.dms.enabled=false` nothing is changed.

**Scope:** the default applies to every `HikariDataSource` bean in the context, not only a DMS-specific one, so a second
MySQL/MariaDB pool without an explicit level also gets READ COMMITTED. Pools configured through `dataSourceClassName` /
`dataSourceProperties` (no `jdbcUrl`) are not touched; set `transaction-isolation` for those yourself.

**Release note:** since this release, Spring apps on MySQL/MariaDB run DMS phase 2 at READ COMMITTED by default. Set
`spring.datasource.hikari.transaction-isolation` to keep another level.

The MySQL Testcontainers test `DmsApiMysqlConcurrentBranchTest` (hitorro-dms-api) needs Docker and is skipped without it. Its concurrency test builds the DMS on a Hikari pool that only the post-processor configures, so it fails without this change. Run it locally with Docker before merging: `mvn -pl hitorro-dms-api -am test -Dtest=DmsApiMysqlConcurrentBranchTest`.

### Search (HITORRO-102, 4.8.0)

`GET /api/v1/search` (`searchObjects`) finds documents, folders and containers by the words in their title, name, note and the
extracted text of their content (txt, html, docx and pdf; the PDF rendition when the content itself has no text). Filters
(`type`, `folder` = a subtree, `owner`, `creator`, `createdFrom`/`createdTo`, `modifiedFrom`/`modifiedTo`, `label`, `mime`,
`format`, `checkedOutBy`) combine with AND; `sort` is `relevance` (default), `modified` or `title`; paging is as for
`listObjects`. Each hit is `{object, snippet, path, score}`: the snippet is HTML-escaped with `<mark>` around the match, `path`
is the folder the object is filed in. The caller gets, and the `total` counts, only what they may browse.

`POST /api/v1/admin/search/reindex` (`reindexSearch`, administrators) rebuilds the index from the database.

```yaml
hitorro.dms.api.search:
  index-path: /var/lib/dms/search   # empty: in memory, empty after every restart
  max-candidates: 5000              # best index hits the database then checks against the caller's access
  auto-bootstrap: false             # build the index in the background at start-up when it is empty
```

Run the admin re-index once after turning search on or after setting an index path. The index is kept current after every
commit (new versions, check-in, lock, labels, owner, patches, renditions, move, link, delete); a failure there never fails the
mutation. Needs `hitorro-basedms` 4.8.0.

### Deleting files and the orphan sweep (HITORRO-106, 4.9.0 on basedms 4.9.0)

Deleting an object, version or rendition now deletes its content files from File stores after the commit (a failure is
recorded and retried; a file shared by several rows stays until the last reference goes).
`POST /api/v1/admin/files/orphan-sweep?delete=false&minAgeMinutes=60` (`sweepOrphanFiles`, administrators only: 401
anonymous, 403 otherwise) lists the files no content row references, with count and size per store. It is a **dry run
unless `delete=true`**. Files younger than `minAgeMinutes` are never touched; the default and the minimum is 60 and a
smaller value is a 400. A real run deletes nothing in a store none of whose files the database references (`refused:
true` for that store: a wrong or empty database looks like that), and nothing at all if the references cannot be loaded.
See basedms `docs/file-deletion-and-orphan-sweep.md`.

### Start-up without errors (HITORRO-108, 4.9.1 on hitorro-util 4.0.1 and basedms 4.9.1)

A HiTorro Spring Boot app now starts with no ERROR lines and no stack traces:

- hitorro-util 4.0.1: `env.uptime` (run by hitorro-all's `basicservice.scr`) uses the JVM start time when there is
  no command line, and a failing command with no HTTP response is reported instead of failing with an NPE.
  `POST /api/commands/execute` therefore answers `success:false` for a command that throws (it said `success:true`).
- `HT_DATA` follows `ht_data` (by default `HT_BIN/data`), so HiTorro's reference data such as `iso639.psv` is read
  from `HT_BIN/data`, not `HT_HOME/data`.
- The starter brings `hitorro-util` 4.0.1; an application that also pulls HiTorro libraries in directly should
  check `mvn dependency:tree -Dincludes=com.hitorro:hitorro-util` shows 4.0.1 (Maven's nearest-wins).
- `RealStartupNoErrorLogTest` runs the real start-up (`ServiceContextManager`, `BasicService` and its start-up
  script; hitorro-all's `basicservice.scr` when a checkout is found, `-Dhitorro.all.dir=...`) and fails on any
  ERROR line in log4j 1.x or logback, on an exception printed to stderr, and on an unknown script command.
