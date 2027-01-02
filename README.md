# React + Spring Boot REST Microservices

A full-stack blogging app in one [monorepo](https://monorepo.tools/): a [React](https://react.dev/) web app, a REST API gateway with an [OpenAPI](https://www.openapis.org/) document generated from its code, and [gRPC](https://grpc.io/) microservices, built in Java with [Spring Boot](https://spring.io/projects/spring-boot) on the back end. It is meant for learning and as a starting point for new projects.

## Features

- **Web app**: a React single-page app built with [Vite](https://vite.dev/): sign up, log in, reset a forgotten password, manage the account, and write, edit and comment on posts, with new posts and comments appearing live.
- **REST API gateway**: code first on [Spring MVC](https://docs.spring.io/spring-framework/reference/web/webmvc.html): the controllers and their request records are the single source of the request validation ([Bean Validation](https://beanvalidation.org/)) and the [OpenAPI](https://www.openapis.org/) document ([springdoc-openapi](https://springdoc.org/), Swagger UI included), with live updates over server-sent events, embedding of related records with one lookup per page, filtering and sorting with JSON `where` and `orderBy` inputs, and cursor pagination.
- **Search**: one `GET /search` over posts, comments and authors (by name, never by email) with [OpenSearch](https://opensearch.org/): ranked by relevance or date, typo tolerant, with `"exact phrases"`, `-exclusions` and alternatives, highlighted matches, filters by type, author and date, and cursor pages. Drafts and their comments are found by their author only. The index follows every change through a transactional outbox, so a write is never lost on its way to it.
- **gRPC microservices**: users, posts, comments, search and mail, each a Spring Boot app with its own data store (PostgreSQL, or OpenSearch for search) and [Protocol Buffers](https://protobuf.dev/) contracts, served with [Spring gRPC](https://docs.spring.io/spring-grpc/reference/).
- **Security**: HTTP-only cookie auth with rotating refresh tokens ([Spring Security](https://spring.io/projects/spring-security)), CSRF and CORS protection, Redis-backed rate limits, request validation and limits, and error masking.
- **Operations**: distributed tracing with [Micrometer Tracing](https://docs.micrometer.io/tracing/reference/) and [OpenTelemetry](https://opentelemetry.io/) across the gateway and every service (viewed in [Jaeger](https://www.jaegertracing.io/)), structured JSON logs with request and trace ids, gRPC and HTTP health checks, PgBouncer connection pooling and a Redis read cache.
- **Delivery**: JUnit suites with [Testcontainers](https://testcontainers.com/) and a [JaCoCo](https://www.jacoco.org/jacoco/) coverage gate, [GitHub Actions](https://github.com/features/actions) CI, Docker Compose for local runs, and [Kustomize](https://kustomize.io/) manifests deployed to dev, staging and prod.

## Tech Stack

| Layer | Technologies |
| --- | --- |
| Web app | React, Vite, [TanStack Query](https://tanstack.com/query), [React Router](https://reactrouter.com/), [openapi-typescript](https://openapi-ts.dev/) and [openapi-fetch](https://openapi-ts.dev/openapi-fetch/), nginx |
| API gateway | Spring Boot 4, Spring MVC on Tomcat (virtual threads), [springdoc-openapi](https://springdoc.org/), Bean Validation ([Hibernate Validator](https://hibernate.org/validator/)), server-sent events, Spring Security with JWT (Nimbus), Spring Data Redis |
| Microservices | Spring Boot 4, [Spring gRPC](https://docs.spring.io/spring-grpc/reference/) on grpc-java, Protocol Buffers, Spring Data JPA (Hibernate), [Flyway](https://www.red-gate.com/products/flyway/community/), [Thymeleaf](https://www.thymeleaf.org/) (mail templates), [opensearch-java](https://github.com/opensearch-project/opensearch-java) |
| Data | [PostgreSQL](https://www.postgresql.org/), [PgBouncer](https://www.pgbouncer.org/), [Redis](https://redis.io/), [OpenSearch](https://opensearch.org/) 3 |
| Observability | Micrometer Observation and Tracing with the OpenTelemetry bridge, OTLP, the [OpenTelemetry Collector](https://opentelemetry.io/docs/collector/), [Jaeger](https://www.jaegertracing.io/), Spring Boot structured logging (Elastic Common Schema) |
| Tooling | Java 27, [Gradle](https://gradle.org/) (wrapper included, Kotlin DSL), [Spotless](https://github.com/diffplug/spotless) with google-java-format, JUnit 5, AssertJ, Mockito, Testcontainers, [GreenMail](https://greenmail-mail-test.github.io/greenmail/), JaCoCo, TypeScript, ESLint, Vitest, GNU Make |
| Delivery | Docker, Docker Compose, [Mailpit](https://mailpit.axllent.org), GitHub Actions, GitHub Container Registry, Kubernetes with Kustomize |

## Contents

- [Getting Started](#getting-started)
- [Project Structure](#project-structure)
- [Architecture](#architecture)
- [Layers](#layers)
- [Logging and Errors](#logging-and-errors)
- [Tracing](#tracing)
- [Health Checks](#health-checks)
- [Testing](#testing)
- [Deployment](#deployment)
- [License](#license)

## Getting Started

### Prerequisites

Install the following on your machine:

1. A JDK 27, such as [Eclipse Temurin](https://adoptium.net/) (Gradle needs no install: the build uses the wrapper, `./gradlew`)
2. [Node.js](https://nodejs.org/) 26 or later, for the web app
3. [Docker](https://www.docker.com/) with Docker Compose (the integration tests use it too, through Testcontainers)
4. GNU Make (preinstalled on macOS and most Linux distributions; on Windows, use WSL)

### Running

1. In a terminal, go to the project's root folder and run `make start`. It installs the web app's npm dependencies, formats and lints the code, builds every module, builds the Docker images and starts everything with Docker Compose.

2. Once it is done, the web app runs on [http://localhost:8080](http://localhost:8080), the REST API on [http://localhost:3000](http://localhost:3000), and its documentation, Swagger UI, on [http://localhost:3000/docs](http://localhost:3000/docs), where every operation can be tried (log in with `POST /auth/login` first: the cookies then go with the other calls). The OpenAPI document itself is at [`/docs/openapi.json`](http://localhost:3000/docs/openapi.json) and [`/docs/openapi.yaml`](http://localhost:3000/docs/openapi.yaml), and committed as [`api-gateway/openapi.json`](api-gateway/openapi.json).

   Mailpit catches every email the app sends: read them on [http://localhost:8025](http://localhost:8025). Password reset links lead to the web app.

   Every request is traced: follow it through the gateway and the microservices in Jaeger on [http://localhost:16686](http://localhost:16686) (see [Tracing](#tracing)).

3. To work on the web app with hot reload, keep the stack running and run `make web-dev`: the Vite dev server on [http://localhost:5173](http://localhost:5173) forwards `/api` to the gateway on port 3000 (or `GATEWAY_URL`). The gateway's `PASSWORD_RESET_URL` still points at port 8080.

4. To call the API from another client, send JSON (`content-type: application/json`) or add an `x-csrf-protection` header to a request that changes data (see [Security](#security)), and keep the cookies it answers with. With `curl`: `curl -c cookies -b cookies -H 'content-type: application/json' -d '{"email":"jane@example.com","password":"..."}' http://localhost:3000/auth/login`, then `curl -b cookies http://localhost:3000/me`.

5. Run `make docker-teardown` to stop and remove the containers.

To run one service outside Docker, build once with `make build`, then start it with Gradle from the root, such as `./gradlew :microservices:users-svc:bootRun`, with the environment variables of its section below (the defaults point at `localhost`).

### Make Targets

The root `Makefile` holds the project-wide tasks. Run `make help` to list them.

| Target | What it does |
| --- | --- |
| `make install` | Installs the web app's npm dependencies (Gradle downloads the Java ones as it builds) |
| `make lint` | Formats the Java code and the POMs with Spotless, and fixes what ESLint can fix in the web app |
| `make build` | Compiles every module (the gRPC code generated from `proto/` included) and packages the services, without tests, then builds the web app |
| `make test` | Runs every test with its coverage check (`./gradlew check`, then the web app's suite); the integration tests need Docker |
| `make openapi` | Writes the gateway's OpenAPI document to `api-gateway/openapi.json` and regenerates the web app's API types |
| `make web-dev` | Runs the web app's dev server on port 5173, forwarding `/api` to the gateway |
| `make docker-build` | Builds the Docker images |
| `make docker-start` | Starts all containers with Docker Compose |
| `make docker-teardown` | Stops and removes the containers |
| `make start` | Runs install, lint, build, docker-build and docker-start in order |
| `make proto-docs` | Generates `docs/proto/docs.md` from the `.proto` files |
| `make jwt-secret` | Prints a random secret for the `JWT_*_SECRET` variables |

## Project Structure

```text
.
├── proto/                   # The shared .proto files, and the Java gRPC code Gradle generates from them
├── libs/
│   ├── platform/            # What every service shares: gRPC interceptors, health, errors, logging and tracing setup
│   └── data/                # What the database-backed services share: where/orderBy queries over JPA, the read cache, the search feed
├── api-gateway/             # Spring MVC REST API gateway (openapi.json is generated from the code)
├── microservices/
│   ├── users-svc/           # Users and authentication data (PostgreSQL, JPA and Flyway)
│   ├── posts-svc/           # Posts (PostgreSQL, JPA and Flyway)
│   ├── comments-svc/        # Comments (PostgreSQL, JPA and Flyway)
│   ├── search-svc/          # Keeps the OpenSearch index current and answers searches
│   └── mailer-svc/          # Renders and sends account emails over SMTP
├── web-app/                 # React + Vite single-page app, served by nginx
├── k8s/                     # Kustomize base and dev, staging and prod overlays
├── observability/           # OpenTelemetry Collector and Jaeger configuration for Docker Compose
├── docs/                    # Diagrams and the generated gRPC API docs
├── .github/                 # CI, Kubernetes manifest checks, deployment and Dependabot
├── Dockerfile               # Builds the image of the gateway or of any microservice
├── docker-compose.yaml      # Runs the whole stack locally
├── build-logic/             # The Gradle conventions every Java project applies (compiler, tests, coverage, formatting)
├── gradle/                  # The version catalog (libs.versions.toml) and the Gradle wrapper
├── settings.gradle.kts      # The Gradle build of every Java project
└── Makefile                 # Project-wide tasks (`make help` lists them)
```

## Architecture

The web app talks only to the REST API gateway, which exposes the microservices behind it as one API of resources. The gateway's controllers call the gRPC microservices, whose services and messages are defined with [Protocol Buffers](https://protobuf.dev/) in `proto/src/main/proto`. Each microservice fulfills its requests, whether they are database operations or calls to other systems such as an SMTP server. The gRPC API reference is generated into [`docs/proto/docs.md`](docs/proto/docs.md).

### Architecture Diagram

![Architecture Diagram](docs/img/archi-diagram.png)

This architecture implements the following microservice design patterns:

1. [Microservice Architecture](https://microservices.io/patterns/microservices.html)
2. [Subdomain Decomposition](https://microservices.io/patterns/decomposition/decompose-by-subdomain.html)
3. [Externalized Configuration](https://microservices.io/patterns/externalized-configuration.html)
4. [Remote Procedure Invocation](https://microservices.io/patterns/communication-style/rpi.html)
5. [API Gateway](https://microservices.io/patterns/apigateway.html)
6. [Database per Service](https://microservices.io/patterns/data/database-per-service.html)

### Data Model

The API's resources are users, posts and comments, and the relations between them, shown below.

![Data Model](docs/img/graph-model.png)

1. Users write both posts and comments, so a user is the author of posts and comments (`/users/{id}/posts`, `/users/{id}/comments`, and the signed-in user's `/me/posts`).
2. A post is authored by a user, and comments can be submitted on it (`/posts/{id}/comments`).
3. A comment is authored by a user and belongs to a post.

A record names its relations by id (`authorId`, `postId`); `expand` embeds them instead (see [Embedding related records](#embedding-related-records)).

### Modules

The Java code is one [Gradle](https://gradle.org/) multi-project build. The version catalog (`gradle/libs.versions.toml`) imports Spring Boot's dependency management and pins every other version once, and the convention plugins in `build-logic` set up the compiler, the tests, the coverage gate and the formatting the same way for every project; each service is a project that depends on the shared ones:

- `proto` compiles the `.proto` files into Java messages and gRPC stubs at build time ([protobuf-gradle-plugin](https://github.com/google/protobuf-gradle-plugin)), so no generated code is committed or copied between packages.
- `libs/platform` is a Spring Boot auto-configuration that every service and the gateway get by depending on it: the gRPC interceptors (request ids, call logs, error statuses), the gRPC health service, and the defaults read from the environment (logging, tracing, the gRPC port).
- `libs/data` is another, for users-svc, posts-svc and comments-svc: the where/orderBy queries over JPA, the read cache, the error statuses of database failures, the readiness check and the search feed.

## Layers

### Web Layer

`web-app/` is a single-page blog built with [React](https://react.dev/) and [Vite](https://vite.dev/): sign up, log in and out, forgot and reset password, the account (profile, email, password, deletion), the feed of published posts with title search, a post with its comments, writing, editing, drafting and deleting posts, editing and deleting comments, and each author's page. New posts and comments appear live, through the gateway's `post-added` and `comment-added` event streams.

- **Same origin.** The app calls the API under `/api` on its own origin, so the `SameSite=Strict` auth cookies go with every request and no CORS is needed. The Vite dev server, nginx (Docker Compose) and the Kubernetes HTTPRoute forward `/api/...` to the gateway's `/...` (`/api/posts` is `/posts`), event streams included (nginx does not buffer them).
- **Typed calls.** The gateway's tests keep its OpenAPI document in [`api-gateway/openapi.json`](api-gateway/openapi.json) (the test fails when the file no longer matches the code). [openapi-typescript](https://openapi-ts.dev/) turns it into `web-app/src/api/generated/openapi.ts`, which is committed, and [openapi-fetch](https://openapi-ts.dev/openapi-fetch/) types every call against it: a path, parameter, body or response that the gateway does not have fails the type check. CI fails when either file is out of date. After changing the gateway's API, run `make openapi`. The web app's tests answer its requests by the operationIds of the same document, so a request to a route the gateway does not have fails them too.
- **Sessions.** A request refused with `UNAUTHENTICATED` (401) triggers one `POST /auth/refresh`, however many failed together (a refresh token works only once), and is sent again; if the refresh fails, the app shows the user as logged out. Every request carries the `x-csrf-protection` header.
- **Live updates.** The feed and a post's comments listen to the gateway's event streams with [`EventSource`](https://developer.mozilla.org/docs/Web/API/EventSource), which reconnects by itself when the connection drops.
- **Data.** [TanStack Query](https://tanstack.com/query) caches the results; lists load a page at a time with the pages' cursors (`pageInfo.endCursor`), and ask for the authors with `expand=author`. Routing is [React Router](https://reactrouter.com/).
- **Serving.** The image is [nginx-unprivileged](https://github.com/nginx/docker-nginx-unprivileged): non-root, read-only root filesystem, a Content-Security-Policy that allows only the app's own origin, hashed assets cached for a year and `index.html` revalidated on every visit.

### API Layer

`api-gateway/` is a [Spring MVC](https://docs.spring.io/spring-framework/reference/web/webmvc.html) REST API on Tomcat, which serves each request on a virtual thread. It listens for client requests and calls the right microservices to fulfill them, over blocking gRPC stubs with a deadline on every call (`GRPC_TIMEOUT_MS`).

| Resource | Operations |
| --- | --- |
| Auth | `POST /auth/signup`, `/auth/login`, `/auth/refresh`, `/auth/logout`, `/auth/forgot-password`, `/auth/reset-password` |
| The signed-in user | `GET`, `PATCH` and `DELETE /me`, `PUT /me/email`, `PUT /me/password`, `GET /me/posts` |
| Users (signed-in users only) | `GET /users`, `/users/count`, `/users/{id}`, `/users/{id}/posts`, `/users/{id}/comments` |
| Posts | `GET` and `POST /posts`, `GET /posts/count`, `GET`, `PATCH` and `DELETE /posts/{id}`, `GET /posts/{id}/comments` |
| Comments | `GET` and `POST /comments`, `GET /comments/count`, `GET`, `PATCH` and `DELETE /comments/{id}` |
| Search | `GET /search` (see [Search](#search)) |
| Event streams | `GET /posts/events` (`post-added`), `GET /posts/{id}/comments/events` (`comment-added`) |
| Health | `GET /healthz`, `GET /readyz` |

#### Code-first OpenAPI

The API is code first: the controllers and their request and response records, annotated with [Bean Validation](https://beanvalidation.org/) constraints and [Swagger annotations](https://github.com/swagger-api/swagger-core/wiki/Swagger-2.X---Annotations), are the single source of both the request validation and the [OpenAPI 3](https://spec.openapis.org/oas/v3.0.3) document. Nothing is written by hand twice:

- **Validation.** Each body and query string is read into its record, and anything the record does not declare is refused (an unknown property or query parameter, or a value of the wrong type, such as `"1"` for a number), with HTTP 400 and one message per invalid field. Path ids must be UUIDs.
- **Document.** [springdoc-openapi](https://springdoc.org/) builds the document from the same classes at startup: every operation with its summary, parameters, body, responses (each error response with the shared `Error` schema) and the cookies it needs, and serves it outside production with [Swagger UI](https://swagger.io/tools/swagger-ui/) at `/docs`, as JSON at `/docs/openapi.json` and as YAML at `/docs/openapi.yaml`. The operationIds are the controllers' method names (`getPosts`, `createComment`, ...).
- **Committed.** A test of the gateway (`OpenApiDocumentE2eIT`) keeps the document in [`api-gateway/openapi.json`](api-gateway/openapi.json) and fails when it no longer matches the code; `make openapi` writes it again. The web app's API types are generated from it, so a change to the API shows in review as a diff of that file, and CI fails when the two are out of step.

#### Lists, Filtering and Sorting

Lists (`GET /users`, `/posts`, `/me/posts`, `/comments` and the posts and comments of a user or post) answer a page: `{ "data": [...], "pageInfo": { "startCursor", "endCursor", "hasNextPage", "hasPreviousPage" } }`. Page forward with `first` and `after` (the previous page's `endCursor`), or back with `last` and `before` (mixing the two directions, or `last` without `before`, is refused with 400); pages hold 1 to 100 records, 25 by default. `q` searches the main text field (`name`, `title` or `text`), case-insensitively.

Each email has one account: users-svc keeps a unique index on it, so two signups (or email changes) racing for one email get `Email taken` for the second.

Drafts are private: `GET /posts`, `/posts/count`, `/posts/{id}` and `/users/{id}/posts` show a draft only to its author (sign-in is optional there), and so are their comments. comments-svc keeps, on each comment, whether its post is a draft and who wrote it (`setPostVisibility`); comments written before it did are brought in line with their posts by the gateway, in the background once it has started, which takes one query once none is left. A user's email is shown only to themselves, on `/me`; `/users` and `/users/{id}` give public profiles.

`where` and `orderBy` filter and sort, as JSON in the query string, and the gateway passes them to the microservices unchanged, as JSON in the `commons.Query` gRPC message. The counts (`/users/count`, ...) take `q` and `where` too:

```http
GET /posts?first=10&where={"published":{"equals":true},"title":{"contains":"spring","mode":"insensitive"}}&orderBy=[{"createdAt":"desc"}]
```

Each model has its own `*WhereInput` (`AND`, `OR`, `NOT` and a filter per field: `StringFilter`, `UuidFilter`, `IntFilter`, `BoolFilter` or `DateTimeFilter`) and `*OrderByInput`, validated like a body and described in the OpenAPI document; a filter nests at most 10 levels. Relations are filtered by id (`{"authorId":{"equals":"..."}}`), and the API's field names (`authorId`, `postId`) are translated to the services' (`author`, `post`). Scoping that the gateway adds, such as the author in `/me/posts`, is combined with the client's `where` using `AND`.

The microservices expose query and write RPCs (`findMany`, `findUnique`, `findFirst`, `count`, `create`, `update`, `deleteMany`), and `libs/data` answers them with JPA: each `where` becomes a Criteria API predicate (`WhereTranslator`), each `orderBy` an order, and pages are keyset pages, sorted by the requested fields and then by id, so that a cursor (a record's id) is stable. An unknown field, operator or value type is answered with `INVALID_ARGUMENT`, which the gateway shows as `BAD_USER_INPUT`.

#### Embedding Related Records

A post or comment names its author (and a comment its post) by id. `expand=author` (and `expand=post` for comments) embeds the records instead, on lists, single records, writes and event streams alike. The related records of a whole page are looked up together, so a list costs one call to a microservice per relation, not one per record (the N+1 problem): the authors of a page of 100 posts take one `findMany` (`id in [...]`) to users-svc. Nothing is kept between requests (or between the events of a stream), so a record is never shown as it was before a change. The code is in `api-gateway/src/main/java/com/benjsicam/blog/gateway/expand/`.

#### Event Streams

The gateway announces new records over [server-sent events](https://html.spec.whatwg.org/multipage/server-sent-events.html), which browsers read with `EventSource`:

- `GET /posts/events`: a `post-added` event for each post published (created published, or a draft published).
- `GET /posts/{id}/comments/events`: a `comment-added` event for each comment on that post.

Each event's `data` is the record as JSON, with `expand` applied. The gateway asks clients to reconnect after 3 seconds (`retry`) and sends a comment every 25 seconds to keep idle connections open through proxies. Events go through Redis pub/sub, so a client connected to any gateway replica gets the events of every replica.

#### Security

The gateway authenticates with HTTP-only cookies ([Spring Security](https://spring.io/projects/spring-security) reads the access token from its cookie as a JWT bearer token), so it guards against other sites using them:

- **CSRF**: a request that changes data (`POST`, `PUT`, `PATCH`, `DELETE`) must be JSON (`content-type: application/json`) or carry an `x-csrf-protection` header (any value), or it is refused with 403 before its body is read. Browsers send neither cross-site without a CORS preflight.
- **CORS**: only the origins in `CORS_ORIGINS` (comma-separated, e.g. `https://app.example.com`) may call the API from a browser, with credentials. None by default: Swagger UI, on the gateway's own origin, needs none. The cookies are `SameSite=Strict`, so a front end on another origin must be on the same site (e.g. `app.example.com` for `api.example.com`).
- **Cookies**: `HttpOnly`, `SameSite=Strict`, and `Secure` in production (`SPRING_PROFILES_ACTIVE=production`). The OpenAPI document declares them as the `access-token` and `refresh-token` security schemes.
- **Tokens**: HS256 JWTs signed with `JWT_ACCESSTOKEN_SECRET` and `JWT_REFRESHTOKEN_SECRET`, which must be at least 32 bytes each (HS256 needs a 256-bit key; `make jwt-secret` prints one), and checked for their issuer (`JWT_ISSUER`) and audience (`JWT_AUDIENCE`). The gateway does not start without them.
- **Refresh tokens**: each login starts a session in Redis that holds its one valid refresh token. Refreshing replaces the token, so each works once; a token used a second time (a copy, possibly stolen) revokes its session. Logging out revokes the session, so the refresh cookie stops working even if it was copied. Logging out does not revoke the access token, which stays valid until it expires (30 minutes).
- **Forgotten password**: `POST /auth/forgot-password` emails a link to reset the password, and always answers 202, before the account is even looked up, so that neither the answer nor its timing tells whether an email has an account. The link carries a 256-bit random token that Redis keeps only as a SHA-256 hash; it works once, for 30 minutes, and a newer link, a password change or an email change revokes it. `POST /auth/reset-password` sets the new password with the token and revokes every session and access token of the account, and clears its failed-login count. The link leads to `PASSWORD_RESET_URL`, the web app's page that reads the `token` query parameter and calls `/auth/reset-password`.
- **Email or password change**: revokes every session and every access token of the account at once, on every device, through a per-account token version in Redis that each token carries (`ver` claim) and that every authenticated request checks. The session that made the change gets new cookies and stays signed in.
- **Passwords** are hashed with bcrypt (cost 10), and are 8 characters to 72 bytes: bcrypt reads no more than 72 bytes, so a longer password is refused rather than cut short.
- **Rate limits** (in Redis, so shared by every gateway replica): login 50 attempts per client address, and failed logins only: 10 per account and address, and 100 per account from every address, per 15 minutes (so that someone else's wrong passwords lock an account's owner out only after the higher limit, and resetting the password clears it), signup 10 per address per hour, refresh 120 per address per 15 minutes, `PUT /me/email` and `PUT /me/password` together 10 per account per 15 minutes (both check the current password), forgot-password 10 per address and 3 per account (email as typed) per hour, so that no inbox gets flooded, reset-password 20 per address per 15 minutes, and search 120 per address per minute. The per-account count is for the email as typed, existing or not, so the limit does not reveal which accounts exist, and a successful login clears it. A password reset link that fails before the password is saved (a service down) works again until its original deadline, unless it was revoked meanwhile. Each login attempt reserves a failure against both account limits at once (all or nothing, in one Lua script) before its password is checked, so parallel attempts cannot slip past a limit; a login that works clears the counts, and one a service error ends gives its reservation back. Over a limit, the API answers HTTP 429 with `Retry-After` and the code `TOO_MANY_REQUESTS`. Behind a proxy, set `TRUST_PROXY` (a hop count such as `1`, or the proxies' addresses or CIDRs) so that the client's address is taken from `X-Forwarded-For`; otherwise every client shares the proxy's address. The limits are in `api-gateway/src/main/java/com/benjsicam/blog/gateway/auth/RateLimit.java`.
- **Limits**: request bodies up to 1 MiB; pages of 1 to 100 records (25 by default); `where` and `orderBy` nested at most 10 levels; bodies and query strings hold only what their records declare.
- **Errors**: every error is answered with the same JSON body, the `Error` schema of the OpenAPI document: `{ "statusCode", "code", "message", "requestId"? }`. Errors the client caused (invalid input, 401/403/404, conflicts, rate limits) show their own message (validation errors one per invalid field); anything else is answered 500 with `Unexpected error.` and the request's id, and logged in full (see [Logging and errors](#logging-and-errors)).
- **Production** (`SPRING_PROFILES_ACTIVE=production`): no Swagger UI and no OpenAPI document served.
- Security headers on every response (Spring Security's defaults), with a Content-Security-Policy in production.

### Microservice Layer

The microservices in `microservices/` are Spring Boot apps that serve [gRPC](https://grpc.io/) with [Spring gRPC](https://docs.spring.io/spring-grpc/reference/), on virtual threads. [Protocol Buffers](https://protobuf.dev/) are the data interchange format between the client (the API gateway) and the servers (the microservices). `users-svc`, `posts-svc` and `comments-svc` each own one part of the data model and its database; `search-svc` owns the search index; `mailer-svc` sends email. Each listens on `GRPC_HOST`:`GRPC_PORT` (`0.0.0.0:50051`).

#### Mail

The gateway emails users about what happens to their account, through `mailer-svc`, which renders a [Thymeleaf](https://www.thymeleaf.org/) template (in `microservices/mailer-svc/src/main/resources/templates/mail`), with a plain text alternative, and sends it over SMTP with Spring's `JavaMailSender`:

| Action | Template | To |
| --- | --- | --- |
| `POST /auth/signup` | `welcome` | the new account |
| `POST /auth/forgot-password` | `password-reset` (the reset link) | the account, if the email has one |
| `POST /auth/reset-password`, `PUT /me/password` | `password-changed` | the account |
| `PUT /me/email` | `email-changed` and `email-changed-previous` | the new address and the previous one, so that its owner learns of a change they did not make |
| `PATCH /me` | `profile-updated` (the fields that changed) | the account |

Emails never hold up or fail the user's action: the gateway sends them after answering, and an email that cannot be sent (the mailer or the SMTP server is down, slow or refuses it) is logged with its template and the reason, never with the address or the data. `mailer-svc` sends only its known templates, to a single address, with the fields each template declares (anything else is dropped), and escapes what users typed. SMTP is configured with `SMTP_HOST`, `SMTP_PORT`, `SMTP_SECURE` (`true` for TLS from the start, usually port 465; otherwise STARTTLS, port 587), `SMTP_USER` and `SMTP_PASS` (leave unset for a server that needs no login) and `MAIL_FROM`. Docker Compose runs [Mailpit](https://mailpit.axllent.org), which catches every email: read them on [http://localhost:8025](http://localhost:8025).

#### Search

`GET /search?q=...` searches posts, comments and users with [OpenSearch](https://opensearch.org/), through `search-svc`:

| Parameter | Meaning | Default |
| --- | --- | --- |
| `q` | What to look for, 1 to 200 characters: words (each must match, misspellings forgiven, the last one as a prefix while typing), `"exact phrases"`, `-excluded` words, `this \| that` for either, and `prefix*` | required |
| `type` | `post`, `comment` or `user`, repeated or comma separated | all three |
| `author` | Only what this user wrote (a user id) | anyone |
| `from`, `to` | Only what was created from this time, and before that one (ISO 8601) | any time |
| `sort` | `relevance`, or `newest` first | `relevance` |
| `first`, `after` | Page size (1 to 50) and the cursor of the last result already read | 20 |

Each result has its `type`, its `score`, a `cursor`, its `highlights` (the matching parts of the title, body, text or name, as a list of parts with `match` set on the matches, so a client never has to render HTML) and the record itself as `post`, `comment` or `user`, with the author embedded; the page has `totalCount` and `pageInfo`. Users are found by name only: emails are never indexed. Over 120 searches per minute from one client address, the API answers 429; while OpenSearch is unreachable, 503 `SERVICE_UNAVAILABLE`, and every other route keeps working.

- **Visibility.** Every indexed record carries whether it is a draft and who may see it: a post its author, a comment the author of its post. Searches match drafts only for that user, and the gateway checks again each record it returns, as it does for every read.
- **Never losing a change.** users-svc, posts-svc and comments-svc record each change to a searchable field in a `search_outbox` table, from a database trigger, in the transaction of the change itself. Each serves its outbox as a change feed (`SearchFeedService`); search-svc reads the feeds every second (`SEARCH_POLL_INTERVAL_MS`), with each changed record as it is in the database, indexes it with its change number as an external version (so an older change never overwrites a newer one, and indexing twice is harmless), and only then acknowledges the changes, which deletes them. A change made while search-svc or OpenSearch is down waits in the outbox. Every replica of search-svc can follow the feeds at once.
- **Reindexing.** The index is versioned (`blog-search-v1`, its mapping in `microservices/search-svc/src/main/resources/search/index.json`), behind a read alias (`blog-search`) and a write alias. When search-svc starts with a mapping version the cluster does not have yet, it creates the new index, points the write alias at it, has every service queue all its records again, and swaps the read alias over in one step once they are indexed, so searches use the old index until the new one is full. The same happens when the index is missing, such as on a new cluster. A version is marked filled (in its mapping's `_meta`) only once every record is in, so a fill cut short, by a service that was down or a restart, starts over at the next start.
- **Highlights.** OpenSearch marks the matches with two private-use characters (U+E000 and U+E001), which search-svc strips from the text it indexes, so that what users wrote can never fake a match. (Not control characters: OpenSearch 3's highlighter trims them off a fragment's ends, so a match that starts or ends a field would lose its mark.)
- **Configuration.** `OPENSEARCH_URL` (`http://localhost:9200`), `OPENSEARCH_USERNAME`, `OPENSEARCH_PASSWORD`, `SEARCH_INDEX` (`blog-search`), and `USERS_SVC_URL`, `POSTS_SVC_URL` and `COMMENTS_SVC_URL` for the feeds. The gateway reaches search-svc at `SEARCH_SVC_URL`.

### Persistence Layer

[PostgreSQL](https://www.postgresql.org/) is the database, and [Spring Data JPA](https://spring.io/projects/spring-data-jpa) with [Hibernate](https://hibernate.org/orm/) the object-relational mapper (ORM). Each database-backed microservice (users, posts, comments) owns its own database, with its entity classes in its module and its migrations in `src/main/resources/db/migration`. [Redis](https://redis.io/) carries the gateway's events (pub/sub) and holds its security state, and a second Redis caches records for the services (see [Caching](#caching)).

#### Filtering and Sorting

The gateway's `where` and `orderBy` reach the microservices unchanged, and become JPA Criteria queries there (see [Lists, Filtering and Sorting](#lists-filtering-and-sorting)).

#### Migrations

The services apply their pending [Flyway](https://www.red-gate.com/products/flyway/community/) migrations when they start (Flyway takes a lock, so replicas starting together apply each migration once). Set `DB_MIGRATE=false` to run them separately instead, for example from a Kubernetes Job. To change a schema, add the next `V<timestamp>__<change>.sql` file to the service's `db/migration` folder and change its entity to match: Hibernate validates nothing and creates nothing (`ddl-auto=none`), and the integration tests run every migration against a real PostgreSQL.

The services build their connection from `DB_HOST`, `DB_PORT`, `DB_USERNAME`, `DB_PASSWORD`, `DB_DATABASE` and `DB_SCHEMA` (Spring's own `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` win over them).

#### Connection Pooling

Each service keeps a small pool of its own ([HikariCP](https://github.com/brettwooldridge/HikariCP), Spring Boot's default), and [PgBouncer](https://www.pgbouncer.org/) sits between the services and PostgreSQL, in transaction pooling mode: a Postgres connection is lent to a client only for the length of a transaction, so many service replicas share a small, capped number of server connections. Services keep their connections to PgBouncer when Postgres restarts or fails over; PgBouncer reconnects behind them, and queued queries wait up to `QUERY_WAIT_TIMEOUT` instead of failing at once.

- **Docker Compose** runs one pooler per database (`users-pgbouncer`, `posts-pgbouncer`, `comments-pgbouncer`) on that database's private network.
- **Kubernetes** runs a `pgbouncer` Deployment in front of the external database, reachable only from users-svc, posts-svc and comments-svc (see [k8s/README.md](k8s/README.md#connection-pooling)).

The services use two addresses:

| Variable | Points at | Used by |
| --- | --- | --- |
| `DB_HOST`/`DB_PORT` | PgBouncer | JPA and every query at run time |
| `DB_DIRECT_HOST`/`DB_DIRECT_PORT` | PostgreSQL | Flyway's migrations |

Migrations bypass the pooler because Flyway holds a session-level lock and needs one server session for the whole run. Without `DB_DIRECT_HOST`, migrations use `DB_HOST`, which is right when there is no pooler.

The PostgreSQL JDBC driver works with transaction pooling as it is: PgBouncer has `max_prepared_statements` set, so the driver's server-side prepared statements keep working across server connections, and the services name the schema of their tables (`DB_SCHEMA`) in every query rather than rely on a session's `search_path`.

#### Caching

users-svc, posts-svc and comments-svc cache their records by id in Redis, for `CACHE_TTL_SECONDS` (300 by default), shared by every replica of a service. These are the reads made most: the gateway looks up the signed-in user on every authenticated request, and the author of each post and comment, and the post of each comment, it returns. Both ways of reading by id go through the cache: `findUnique`, and a `findMany` whose `where` is only `{ id: { in: [...] } }` (no `select`, `orderBy` or cursor, and a page that holds every id), as a batch of lookups by id sends. A batch takes one `MGET`, and one database query for the records the cache does not hold. Each service caches only its own records, next to its database, and uncaches them in the same code that writes them (`libs/data`'s `RecordStore` and `EntityCache`), so no other component has to know when a record changes.

- **Writes.** `update` and `deleteMany` mark the records they change in Redis before writing (for 60 seconds, longer than a database call can take, renewed after the write), and a marked record is neither served from the cache nor cached again. So a read that started before a write cannot cache what it read once the write is done, on any replica (unless that read took longer than the 60 seconds), and a record is not served older than its last write. `deleteMany` works in batches of 1,000: it looks up the ids that its `where` matches, marks them, and deletes exactly those, until a batch is not full. `create` needs nothing: no miss is cached.
- **Failures.** Reads fail open: while Redis is down or slow (500 ms), they read the database, and one warning is logged when the cache goes away and one line when it is back. Writes that change cached records fail closed: if they cannot mark the records, they do not happen, and answer `UNAVAILABLE`, so that Redis coming back can never serve a record from before them. Creating records and every read keep working without Redis.
- **Not cached, on purpose:**
  - The password hash. `findUnique` and `findMany` of users-svc leave it out, cached or not (`findMany` returns it only when its `select` asks for it); login and the current-password checks of `PUT /me/email` and `PUT /me/password` ask for it with `findFirst`, from the database. The signed-in user that the gateway keeps for a request no longer carries it either.
  - Revocation state: the per-account token versions, refresh sessions and password reset tokens stay in the gateway's Redis and are read on every request, so a cached user can never outlive a sign-out, a password change or a revoked token. A deleted account is uncached when it is deleted, so its tokens stop working at once.
  - Lists and counts (any other `findMany`, `findFirst`, `count`): their keys would be every possible `where`, `orderBy` and cursor, and any write could change any of them. Their indexes in Postgres serve them.
- **Separate Redis.** The cache uses a Redis of its own (`entity-cache` in Docker Compose and Kubernetes), bounded with `maxmemory` and `allkeys-lru`, without persistence. The gateway's Redis must never evict (`noeviction`): an evicted token version would make revoked tokens valid again. Keys are prefixed with the service (`users-svc:user:v1:<id>`), and the `v1` changes with what is cached, so that two versions of a service never read each other's records during a rollout. The services reach it at `REDIS_HOST`, `REDIS_PORT` and `REDIS_PASSWORD`.

## Logging and Errors

Every service logs with Spring Boot's [structured logging](https://docs.spring.io/spring-boot/reference/features/logging.html#features.logging.structured): one JSON object per line on stdout ([Elastic Common Schema](https://www.elastic.co/guide/en/ecs/current/index.html)), for Docker or the cluster's log collector, with the level, an ISO timestamp, the service's name and version, the logger and thread, and the `requestId`, `traceId` and `spanId`.

| Variable | Values | Default |
| --- | --- | --- |
| `LOG_LEVEL` | `fatal`, `error`, `warn`, `info`, `debug`, `trace`, `silent` (`fatal` is logged as `error`, and `silent` turns logging off) | `info` |
| `LOG_FORMAT` | `json`, or `pretty` for Spring Boot's console format | `json` |
| `GRPC_TIMEOUT_MS` (gateway) | Deadline of each call to a microservice, in milliseconds | `10000` |

These are read by `libs/platform` for every service; any Spring property (`LOGGING_LEVEL_COM_BENJSICAM=debug`, for instance) still works on top of them.

- **Request ids**: the gateway takes the id from an `X-Request-Id` header (from a proxy in front of it, or the client) when it is usable (up to 128 letters, digits and `._:-`), or makes one, and answers it in the `X-Request-Id` response header. It sends it to the microservices in the `x-request-id` gRPC metadata of every call, so every log line of a request, in every service, carries the same `requestId` (in the MDC). An event stream keeps the id of the request that opened it.
- **Gateway**: one line per HTTP request once it is answered (method, path without the query string, client address, user agent, status, duration), at `warn` for 4xx and `error` for 5xx; the health probes are not logged. Failed logins (with a hash of the email, never the email), exceeded rate limits (`rateLimit`, `limit`, `windowMs`), reused refresh tokens and failed readiness checks are logged as warnings.
- **Microservices**: one line per gRPC call (method, status, duration), at `debug` for health checks and the reads of the search change feeds, which search-svc makes every second. Requests and responses are never logged, since they hold personal data.
- **What is logged**: every value a line carries is added by name (SLF4J key-value pairs), never a whole request, body, header set or entity, so passwords, tokens, cookies and authorization headers never reach a log. The mailer never logs the recipient or the template data, and replaces every email address in an SMTP error (servers quote the recipient) before it is logged or recorded on a span.
- **Errors**: the microservices answer every error with a gRPC status: query mistakes are `INVALID_ARGUMENT`, and database errors get their own by their SQLSTATE (a missing record `NOT_FOUND`, a duplicate `ALREADY_EXISTS`, a missing related record `FAILED_PRECONDITION`, a write conflict `ABORTED`, an unreachable or overloaded database `UNAVAILABLE`); anything else is `INTERNAL`. Their messages are the services' own, never Hibernate's or the database's. The caller's mistakes are logged as warnings, anything else as errors with the stack. The gateway shows the client errors to the client (`BAD_USER_INPUT`, `NOT_FOUND`, `FORBIDDEN`, `CONFLICT`) and masks anything else (see [Security](#security)), logging the original error with its stack and the request's path. A microservice that is down or times out is never mistaken for a wrong password or an invalid token.
- **Start and stop**: a service that fails to start logs why and exits with a non-zero status, for Docker or Kubernetes to restart it. On `SIGTERM` the services stop taking requests, finish the ones in flight (Spring's graceful shutdown), then close their connections.

## Tracing

The gateway and every microservice are traced with [Micrometer Observation](https://docs.micrometer.io/micrometer/reference/observation.html) and [Micrometer Tracing](https://docs.micrometer.io/tracing/reference/), bridged to the [OpenTelemetry](https://opentelemetry.io/) SDK, which Spring Boot sets up: a request is one trace, from the gateway's HTTP span through the gRPC calls it makes to each microservice, down to their SQL queries, Redis commands and mail.

```text
api-gateway ──OTLP/HTTP──┐
users-svc ───────────────┤
posts-svc ───────────────┼──> OpenTelemetry Collector ──OTLP/gRPC──> Jaeger (or another backend)
comments-svc ────────────┤      batching, retries,
search-svc ──────────────┤      memory limits
mailer-svc ──────────────┘
```

- **What is traced**: the gateway's HTTP requests, named after their route (`http get /posts/{id}`), its Redis commands (by command name only: their arguments hold tokens and emails), and the live events it publishes and delivers (`send post-added` and `process post-added`, in the trace of the request that published them); gRPC calls on both sides (Spring gRPC's observation interceptors); in users-svc, posts-svc and comments-svc, every SQL query ([datasource-micrometer](https://github.com/jdbc-observations/datasource-micrometer), without its parameters) and the read cache's Redis commands; in mailer-svc, the SMTP send (`smtp send`, with the template's name in `app.mail.template`, never the address); in search-svc, one client span per OpenSearch request (`search blog-search`, `bulk blog-search-write`; `db.system.name` `opensearch`, never the query's text or the documents), `index <type>` around each batch of changes it indexes, and `prepare <index>` when it starts. Unexpected errors are recorded on the span, with the exception.
- **What is not traced**: the probes (`/healthz`, `/readyz`, the gRPC health service) and the reads of the search change feeds, every second and mostly empty, with everything they do (an observation predicate in `libs/platform` and the gateway leaves them out), and Spring Security's own filter spans.
- **Propagation**: [W3C Trace Context](https://www.w3.org/TR/trace-context/) and baggage, in the HTTP headers that reach the gateway and in the metadata of every gRPC call.
- **Logs and traces**: every log line written in a span carries its `traceId` and `spanId`, and every span of a request carries its `app.request.id` (the `requestId` of its logs and its `X-Request-Id`), so you can go from a log line to its trace and back.
- **Resource**: `service.name` (the application's name), `service.namespace`, `service.version` (the commit the image was built from), `deployment.environment.name`, and in Kubernetes the pod, namespace and node (from `OTEL_RESOURCE_ATTRIBUTES`).
- **Sampling**: head sampling where a trace starts (the gateway), and the services follow the caller's decision, so a trace is kept or dropped whole. Docker Compose keeps every trace; the Kubernetes overlays keep all of them in dev, half in staging and one in ten in prod.
- **Shutdown**: on `SIGTERM` the spans still buffered are exported before the process exits.

Spring Boot does not read OpenTelemetry's [standard environment variables](https://opentelemetry.io/docs/specs/otel/configuration/sdk-environment-variables/) itself, so `libs/platform` maps them to its properties for every service (Spring's own `MANAGEMENT_OPENTELEMETRY_*` and `MANAGEMENT_TRACING_*` properties win over them):

| Variable | Values | Default |
| --- | --- | --- |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | The collector's OTLP endpoint (`/v1/traces` is added for OTLP/HTTP), or `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` for the full URL | none: spans are not exported, though logs still carry trace ids |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `http/protobuf`, or `grpc` (then port 4317) | `http/protobuf` |
| `OTEL_TRACES_SAMPLER` | `parentbased_traceidratio`, `parentbased_always_on`, `parentbased_always_off`, `traceidratio`, `always_on`, `always_off` | `parentbased_always_on` |
| `OTEL_TRACES_SAMPLER_ARG` | The share of traces kept by a ratio sampler, from 0 to 1 | `1` |
| `OTEL_SDK_DISABLED` | `true` turns tracing off | `false` |
| `OTEL_RESOURCE_ATTRIBUTES` | Add resource attributes (`key=value,...`) | |
| `DEPLOYMENT_ENVIRONMENT` | `deployment.environment.name` | `development` |
| `SERVICE_VERSION` | `service.version` (the Docker images get it at build time) | the jar's version |

Only spans go over OTLP: logs go to stdout, and no metrics are pushed.

Docker Compose runs the [OpenTelemetry Collector](https://opentelemetry.io/docs/collector/) ([`observability/otel-collector.yaml`](observability/otel-collector.yaml)) and [Jaeger](https://www.jaegertracing.io/) ([`observability/jaeger.yaml`](observability/jaeger.yaml)), whose UI is on [http://localhost:16686](http://localhost:16686): pick a service, or search by tag, such as `app.request.id=<the X-Request-Id of a response>`. Jaeger keeps the latest traces in memory only. Kubernetes runs the same pipeline (see [k8s/README.md](k8s/README.md#tracing)).

## Health Checks

Every microservice implements the standard [gRPC health checking protocol](https://github.com/grpc/grpc/blob/master/doc/health-checking.md) (`grpc.health.v1.Health`):

- The empty service name, or the service's own name (such as `user.UsersService`), reports readiness: `SERVING` only when its database answers.
- The `liveness` service name reports that the process is up without touching the database.

Docker Compose checks them with [grpc_health_probe](https://github.com/grpc-ecosystem/grpc-health-probe), and the Kubernetes manifests use native gRPC probes (`liveness` for the liveness probe, the default for readiness).

The API gateway serves `GET /healthz` (liveness) and `GET /readyz`, which returns 200 only when every microservice reports `SERVING` and 503 with each service's status otherwise. search-svc is ready when OpenSearch answers, and the gateway's readiness leaves it out: while search is down, only `GET /search` fails.

## Testing

`make test` runs every Java test with `./gradlew check`, then the web app's suite. Each Java project has [JUnit 5](https://junit.org/junit5/) unit tests (`*Test`, run by the `test` task) and integration tests (`*IT`, run by the `integrationTest` task), and its check fails below 85% line or branch coverage ([JaCoCo](https://www.jacoco.org/jacoco/)). The integration tests start what they need with [Testcontainers](https://testcontainers.com/), so they need Docker and nothing else:

```bash
./gradlew check                                        # every project
./gradlew :microservices:users-svc:check               # one project (the projects it uses are built, not tested)
./gradlew :api-gateway:integrationTest --tests '*.AuthE2eIT'
```

- **libs/data and the database-backed services** run against a real PostgreSQL with every migration applied, and a real Redis: the queries, filters, sorting and keyset pages, the error statuses, that records are cached and are not served from the cache after an update or a delete, that each trigger queues a change in `search_outbox` for every write to a searchable field, and that the search feeds serve and acknowledge those changes.
- **search-svc** runs against a real OpenSearch: relevance, typos, phrases, highlights, filters, paging, drafts, deletes, and the swap to a new index version.
- **mailer-svc** sends through [GreenMail](https://greenmail-mail-test.github.io/greenmail/), an SMTP server in the test, and checks each template, its fields and its plain text.
- **The gateway's end-to-end suites** (`api-gateway/src/test/java/.../e2e`) start the whole gateway on a random port, with in-memory fakes of the microservices served over Spring gRPC's in-process transport and a real Redis in a container (sessions, rate limits and the live events go through it as in production), and send their requests over HTTP. They cover every endpoint, validation, auth cookies, refresh token rotation and revocation, revocation on email and password change, password resets, the emails of each action, rate limits, CSRF prevention, CORS, limits, error masking, embedding (one lookup per relation per page), search (the records found checked again, drafts, deletes, search down), event streams and the health endpoints. They also check that the committed OpenAPI document matches the code and is served with Swagger UI, and the gateway's behaviour with the `production` profile (`ProductionE2eIT`, which runs in a JVM of its own).

The web app's [Vitest](https://vitest.dev/) suite (`npm run test:coverage` in `web-app`, which fails below 90% coverage) renders the whole app in [jsdom](https://github.com/jsdom/jsdom) with [Testing Library](https://testing-library.com/), answering its API requests with fakes named by the operationIds of the gateway's OpenAPI document (a request to a route the document does not have fails the test) and publishing stream events in memory, and covers every page and flow: signup, login, logout, session expiry and refresh, password reset, the account forms, the feed, search, paging, live posts and comments, and writing, editing and deleting posts and comments.

[GitHub Actions](.github/workflows/ci.yml) checks the formatting (Spotless) and runs every module's tests with the coverage gate, lints, type checks and tests the web app, checks that the gateway's OpenAPI document and the web app's API types generated from it are current, then builds the Docker Compose stack, waits for every health check to pass and smoke tests it. [Another workflow](.github/workflows/k8s.yml) builds every Kustomize overlay and validates it with kubeconform. All CI/CD runs on GitHub Actions, and Dependabot keeps the Gradle, npm, Docker and Actions dependencies current.

## Deployment

Everything runs in containers. The root [`Dockerfile`](Dockerfile) builds the image of the gateway or of any microservice from the Gradle build (`MODULE`), as a layered Spring Boot jar on a JRE, run as a non-root user with a heap of 60% of the container's memory; the web app has a Dockerfile of its own, and the Docker Compose file runs the whole stack on any machine. For production, [k8s/](k8s/README.md) has Kustomize manifests with dev, staging and prod overlays, horizontal (CPU) and vertical (memory) autoscaling, and hardened pod settings; see its README for prerequisites and sizing. [Istio](https://istio.io/) or another service mesh adds per-request gRPC load balancing, distributed tracing and other observability.

### Continuous Delivery

The [Deploy workflow](.github/workflows/deploy.yml) starts when CI passes on `main` (or by hand from the Actions tab, for the tip of `main`):

1. It builds the seven images and pushes them to GitHub Container Registry as `ghcr.io/benjsicam/react-springboot-rest-microservices/<service>`, tagged with the full commit SHA and `latest`, with signed build provenance (`gh attestation verify oci://<image>:<sha> -R benjsicam/react-springboot-rest-microservices`).
2. It deploys to the `dev`, then `staging`, then `prod` [GitHub Environment](https://docs.github.com/actions/deployment/targeting-different-environments/using-environments-for-deployment): for each it [writes the secret files, pins every image to the commit and applies the Kustomize overlay](.github/workflows/deploy-environment.yml) (namespaces `dev`, `stg` and `prod`), then waits for every Deployment to roll out.

One-time setup in the repository's **Settings**:

- **Environments**: create `dev`, `staging` and `prod`. Limit their deployment branches to `main`, and add required reviewers to `staging` and `prod` so those rollouts wait for an approval. Without reviewers, a green `main` goes all the way to production.
- **Environment secrets**, in each of the three:

  | Secret | Contents |
  | --- | --- |
  | `KUBE_CONFIG` | A kubeconfig (plain YAML) for that cluster, ideally for a service account allowed to manage only that namespace's workloads, config and secrets |
  | `DATABASE_ENV` | The contents of `secrets/database.env` (see `k8s/overlays/<env>/secrets/database.env.example`) |
  | `CACHE_ENV` | The contents of `secrets/cache.env` |
  | `ENTITY_CACHE_ENV` | The contents of `secrets/entity-cache.env` (the read cache's own Redis) |
  | `JWT_ENV` | The contents of `secrets/jwt.env` (secrets of at least 32 bytes: `make jwt-secret`) |
  | `SMTP_ENV` | The contents of `secrets/smtp.env` |
  | `OPENSEARCH_ENV` | The contents of `secrets/opensearch.env` (search-svc's OpenSearch cluster) |

  An optional `APP_URL` environment variable is shown as the deployment's link.
- **Packages**: GitHub Container Registry packages start private. Either make the seven packages public, or give each namespace an image pull secret for `ghcr.io` (a token with `read:packages`) and reference it from the service accounts.

## License

This project is licensed under the [MIT License](LICENSE).
