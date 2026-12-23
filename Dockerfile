# syntax=docker/dockerfile:1
#
# The image of one Spring Boot module of the Maven build: the gateway or a microservice. Built from the
# repository's root, as every module needs the shared proto and libs modules:
#
#   docker build --build-arg MODULE=microservices/users-svc --target microservice -t users-svc .
#   docker build --build-arg MODULE=api-gateway --target api-gateway -t api-gateway .
#
# docker compose builds every image this way (see docker-compose.yaml).

ARG JAVA_VERSION=27

FROM eclipse-temurin:${JAVA_VERSION}-jdk AS build

ARG MODULE

WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY proto/ proto/
COPY libs/ libs/
COPY microservices/ microservices/
COPY api-gateway/ api-gateway/

# The module and the modules it needs; the tests run in CI, not here. The Maven repository is kept between builds.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    ./mvnw --batch-mode --no-transfer-progress --projects "${MODULE}" --also-make package \
      -DskipTests -Djacoco.skip=true -Dspotless.check.skip=true \
  && cp "${MODULE}"/target/*.jar application.jar \
  && java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# The runtime: a JRE, the application's layers (dependencies first, as they change least) and a non-root user
FROM eclipse-temurin:${JAVA_VERSION}-jre AS runtime

WORKDIR /application

COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

USER ubuntu

# The heap takes up to 60% of the container's memory limit, leaving the rest to metaspace, the code cache, thread stacks
# and Netty's direct buffers; an OutOfMemoryError restarts the container
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "application.jar"]

# A microservice: gRPC on 50051, and grpc_health_probe for docker compose's health checks
FROM runtime AS microservice

ARG TARGETARCH=amd64
ARG GRPC_HEALTH_PROBE_VERSION=v0.4.64

# The probe's SHA-256 for each architecture, from the release's checksums.txt, so that a release asset that changed
# is refused rather than run by the health check: update them with the version
ARG GRPC_HEALTH_PROBE_SHA256_AMD64=c31c3681887865fc797338e2c8292c8b4316f608999b0a374d453b3bbc6efdd1
ARG GRPC_HEALTH_PROBE_SHA256_ARM64=40af53764b6991b7865373a56590ffe9794d3b888a345434f7085b7dde14095a

USER root

ADD https://github.com/grpc-ecosystem/grpc-health-probe/releases/download/${GRPC_HEALTH_PROBE_VERSION}/grpc_health_probe-linux-${TARGETARCH} /bin/grpc_health_probe

RUN case "$TARGETARCH" in \
      amd64) sha256="$GRPC_HEALTH_PROBE_SHA256_AMD64" ;; \
      arm64) sha256="$GRPC_HEALTH_PROBE_SHA256_ARM64" ;; \
      *) echo "No checksum of grpc_health_probe for $TARGETARCH" >&2; exit 1 ;; \
    esac \
  && echo "$sha256  /bin/grpc_health_probe" | sha256sum -c - \
  && chmod +x /bin/grpc_health_probe

USER ubuntu

EXPOSE 50051

# The service.version of its traces: the deploy workflow builds the image with the commit it deploys. Last, so that
# a new commit rebuilds no other layer.
ARG SERVICE_VERSION=
ENV SERVICE_VERSION=${SERVICE_VERSION}

# The gateway: HTTP on 3000, and curl for docker compose's health check
FROM runtime AS api-gateway

USER root

RUN apt-get update \
  && apt-get install --yes --no-install-recommends curl \
  && rm -rf /var/lib/apt/lists/*

USER ubuntu

EXPOSE 3000

ARG SERVICE_VERSION=
ENV SERVICE_VERSION=${SERVICE_VERSION}
