# Spring Boot REST microservices blog

Spring Boot 4 on Java 27: a Spring MVC REST gateway (api-gateway) and Spring gRPC microservices (users, posts, comments, search, mailer), JPA and Flyway on PostgreSQL behind PgBouncer, Redis, OpenSearch, a React web app. The API is REST (OpenAPI). One Gradle multi-project build (Kotlin DSL); the web app is an npm package.

This repository is one of the implementations of the same blog, with `react-springboot-graphql-microservices`, `react-golang-rest-microservices` and `react-golang-graphql-microservices`. They keep the same behaviour, limits and conventions, listed below. When you change one of them here, make the same change in the others, or say why not.

## Java style

Java 27 is the target, but the code must read like Java 17 to a Java engineer: records, switch expressions, text blocks and `instanceof` patterns are fine; record patterns in `switch`, unnamed variables (`_`), module imports and preview features are not. Prefer plain classes, constructor injection and small methods over clever streams or generics.

Spotless formats the Java code (google-java-format, AOSP style): run `./gradlew spotlessApply` (or `make lint`) before committing; `check` runs `spotlessCheck`.

## Layout

- `build-logic`: the convention plugins every Java project applies: `blog.java-conventions` (Java 27, `-Xlint:all`, the `test` and `integrationTest` tasks, the JaCoCo gate, Spotless), `blog.library-conventions`, `blog.service-conventions` (the executable `app.jar`). Versions are in `gradle/libs.versions.toml`
- `proto/src/main/proto`: the shared .proto files. Gradle generates the Java messages and stubs from them at build time (nothing generated is committed); `make proto-docs` regenerates `docs/proto/docs.md`
- `libs/platform`: an auto-configuration every service and the gateway depend on: gRPC interceptors (request ids, call logs, error statuses), `QuietCalls` (calls left out of logs and traces), the gRPC health service, and `PlatformEnvironmentPostProcessor` (LOG_*, OTEL_*, GRPC_* variables)
- `libs/data`: for the database-backed services: where/orderBy queries over JPA (`query/WhereTranslator`, `query/RecordQueries`), `store/RecordStore`, the read cache (`cache/EntityCache`), database error statuses (`errors/`), the readiness check, the search feed (`search/`), and `config/DataEnvironmentPostProcessor` (DB_*, REDIS_*, CACHE_TTL_SECONDS)
- `api-gateway/src/main/java/com/benjsicam/blog/gateway`: a package per resource (`auth`, `users`, `posts`, `comments`, `search`, `events`), `http/` (`ErrorCode` and `ErrorMessages`, the error codes and messages; the CSRF, body size and request tracking filters), `expand/`, `query/`, `security/`, `openapi/`, `comments/CommentVisibilityBackfill.java`, `TracingConfiguration.java`. The input limits are constants on the request records (`AuthRequests`, `PostInputs`, `CommentInputs`, `SearchParams`, `query/ListQueries`)
- `microservices/*-svc`: the gRPC services; each database-backed one has its entity, repository and gRPC service, and its Flyway migrations in `src/main/resources/db/migration`
- `microservices/search-svc`: the OpenSearch index (`src/main/resources/search/index.json`, aliases), the indexer that follows the other services' search feeds (`indexing/`), and the queries (`query/`); `api-gateway/.../search` answers `GET /search`
- `web-app`: React app; `src/app/limits.constants.ts` mirrors the gateway's limits

## Commands

- `make build`: compile and package every project without tests (`./gradlew assemble`), then build the web app. `make install` installs the web app's npm dependencies
- `./gradlew check`: every project's unit tests (`*Test`, the `test` task), integration tests (`*IT`, the `integrationTest` task), JaCoCo's 85% line and branch gate and `spotlessCheck`. The integration tests use Testcontainers (PostgreSQL, Redis, OpenSearch), so Docker must be running
- `./gradlew :<project>:check`, such as `:microservices:users-svc:check`: one project (the projects it uses are built, not tested). One test: `:<project>:test --tests '*.<Class>'` (unit) or `:<project>:integrationTest --tests '*.<Class>'` (integration)
- The gateway's end-to-end suites (`api-gateway/src/test/java/.../e2e/*E2eIT`) run every route against in-memory fakes of the microservices (`testing/FakeBackends`) and a real Redis; `ProductionE2eIT` runs in a test task of its own (`productionIntegrationTest`), as Spring gRPC's in-process test server is one per JVM
- `make openapi`: after changing a route: rewrites `api-gateway/openapi.json` and the web app's API types (CI fails when they are stale)
- `npm test`, `npm run test:coverage`, `npm run typecheck`, `npm run lint`: in `web-app`
- `make docker-start`: the whole stack in Docker Compose; after rebuilding a service's image, restart the gateway too (it can keep a channel to the old container's address)

CI checks the formatting, runs every project's tests with the coverage gate, lints, type checks, audits (`npm audit --omit=dev --audit-level=high`) and tests the web app, checks that the web app's API types are current, and smoke tests the Compose stack (search included). Dependabot opens weekly grouped updates for Gradle, npm, Docker and GitHub Actions.

## Shared rules

### Input limits

The gateway refuses a longer value with `BAD_USER_INPUT`, and the web app's forms set the same `maxLength`/`max`:

| Field | Limit |
| ----- | ----- |
| name | 1 to 100 characters |
| email | at most 254 characters |
| password | 8 characters to 72 bytes (bcrypt reads 72 bytes at most: a longer password is refused, never cut short) |
| age | 0 to 150 |
| post title | 1 to 200 characters |
| post body | at most 20000 characters |
| comment | 1 to 2000 characters |
| search query | 1 to 200 characters |

### Drafts and their comments

- A draft (an unpublished post) is visible to its author only: to everyone else it does not exist (`NOT_FOUND`).
- The comments of a draft are visible to the post's author only. Comments carry their post's `postDraft` and `postAuthor`,
  and every read of comments (lists, counts, by id, a user's comments, the new-comment stream or subscription) filters by
  them. Unpublishing a post hides its comments (`setPostVisibility`) before the post changes; publishing shows them after.
- Commenting on a post the user cannot see is `BAD_USER_INPUT` ("Post not found."). After creating a comment the gateway
  checks the post again, in case it was unpublished meanwhile.
- Comments from before comments carried `postDraft` and `postAuthor` (they have no `postAuthor`) are brought in line with
  their posts by the gateway, in the background each time it starts; those of a post deleted meanwhile are deleted.

### Deletes cascade

- Deleting a post deletes its comments.
- Deleting an account deletes the comments on the user's posts, the user's comments, the user's posts, then the user;
  then it clears the auth cookies and revokes every session.
- A cascade step that fails after the main delete is logged with the ids, not returned to the client.

### Search

- One search operation (`GET /search` in the REST APIs, the `search` query in the GraphQL ones) over posts, comments and
  users, answered by search-svc from OpenSearch: an index versioned by its mapping (`blog-search-v<n>`) behind a read
  alias and a write alias, filled again and swapped in at once when the mapping changes.
- Users are found by name only: emails are never indexed.
- Every document carries `draft` and `owner` (a post: unpublished, its author; a comment: its post's `postDraft` and
  `postAuthor`), and a search matches drafts only for their owner. The gateway checks each record it returns again.
- users-svc, posts-svc and comments-svc record every change to a searchable field in a `search_outbox` table, from a
  trigger, in the change's own transaction, and serve it as a feed (`SearchFeedService`). search-svc indexes each change
  with its sequence as an external version and acknowledges only what it indexed, so no change is lost or applied out of
  order.
- Searches are rate limited per client address (120 a minute). While OpenSearch is down only search fails
  (`SERVICE_UNAVAILABLE`), and the gateway's readiness leaves search-svc out.
- Each OpenSearch request is a client span named after its operation and index, never with the query's text; the feeds'
  polls are not traced.
- Highlights are marked with U+E000 and U+E001 (private use), stripped from indexed text: OpenSearch 3's highlighter trims
  control characters off a fragment's ends, so marks such as \u0001/\u0002 vanish when a match starts or ends a field.

### Errors

- Clients see a stable `code` (`BAD_USER_INPUT`, `UNAUTHENTICATED`, `FORBIDDEN`, `NOT_FOUND`, `CONFLICT`,
  `TOO_MANY_REQUESTS`, `INTERNAL_SERVER_ERROR`, ...) and a message written for them, kept in one place in the gateway
  (`http/ErrorCode`, `http/ErrorMessages`).
- Unexpected errors are logged with their stack and trace, and reach clients with no detail: `INTERNAL_SERVER_ERROR` in
  the REST APIs, "Unexpected error." with the request id in the GraphQL ones.
- Microservices answer with gRPC status codes (`INVALID_ARGUMENT`, `NOT_FOUND`, `ALREADY_EXISTS`, `UNAVAILABLE`...),
  which the gateway maps to the codes above.

### Logging

- Structured JSON in production (Spring Boot's ECS structured logging in Java, slog in Go), readable text
  in development (`LOG_FORMAT=pretty`).
- Every line of a request carries its request id (`x-request-id`, taken from the client when usable, else new, and sent
  back) and, when traced, its trace and span ids.
- Passwords, tokens, cookies and authorization headers never reach a log: here every logged value is added by name
  (SLF4J key-value pairs), never a whole request, body or entity. The mailer never logs the recipient or the template
  data (it can hold a password reset link), and replaces every email address in an SMTP error (servers quote the
  recipient) before it is logged or recorded on a span.

### Tracing

- OpenTelemetry in every service, exported over OTLP (here through Micrometer Tracing's OpenTelemetry bridge; the
  standard `OTEL_*` variables are mapped to Spring Boot's properties by `libs/platform`); the W3C trace context crosses
  gRPC calls and pub/sub events, so a request is one trace from the gateway to every service it reaches.
- Live events carry their publisher's trace context in their JSON (`_traceContext`): publishing is a `send <topic>`
  producer span, and each delivery a `process <topic>` consumer span of the same trace, linked to the stream's or
  subscription's own; an event a filter drops is marked `messaging.event.filtered`.
- Redis commands are spans by name only, never their arguments.
- Spans name what was done, never personal data (no emails, passwords or tokens in attributes); sending a mail is a
  client span of its own (`smtp send`, with `app.mail.template`).
- Probes and the search feeds' polls are left out with an `ObservationPredicate`, not a sampler (spans are named only
  when they stop). Their child observations are left out through a flag in the gRPC `Context`, so work they hand to
  another thread must carry it (`Context.current().wrap(...)`).

### Security

- Auth cookies are HttpOnly and SameSite=Strict, and Secure in production. An access token lasts 30 minutes and a
  refresh token 48 hours, each as long as its cookie; refresh tokens are single use, and carry no email. Changing the
  password or email revokes every session; a password reset revokes them again once the password has changed.
- CSRF: a request that changes data must be JSON or carry the CSRF header; CORS allows only the configured origins.
- Signups, logins, token refreshes and password reset requests are rate limited per client address, and reset requests
  per account too, with the same answer whether or not the account exists. Failed logins count per account and client
  address (10 in 15 minutes) and per account (100), reserved before the check and cleared by a successful login, so
  that someone else's wrong passwords do not lock the owner out.
- A user's email is theirs alone: everyone else sees their name and profile without it (`PublicUser` in the REST APIs,
  a null `email` in the GraphQL ones).
- Mail: one plain recipient per message, only the fields a template declares, `http(s)` links only, and a plain text
  alternative with every HTML mail.
- The JWT secrets are at least 32 bytes (HS256 needs a 256-bit key); the gateway does not start with shorter ones.

### Code

- Comments say why, in full sentences; names say what.
- Type checks run TypeScript 7 (`@typescript/native`), named by its path as TypeScript 6 installs a `tsc` too. `typescript`
  is TypeScript 6's API (`@typescript/typescript6`), which typescript-eslint and the code generators still need.
- Every bug fix comes with a test that fails without it; new behaviour comes with tests at the level that shows it works
  (unit, integration or end to end).
- Generated files (the OpenAPI document, the web app's API types, proto docs) are committed and regenerated in the same
  change as their source. The gRPC Java code is generated by the build and never committed.
- No build outputs or binaries in the repository (the Gradle wrapper's jar aside, which CI checks against Gradle's published checksums).
