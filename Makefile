# Root tasks for the web app, the API gateway and the microservices.
# Run `make help` to list them.

SHELL := /bin/bash
.SHELLFLAGS := -eu -o pipefail -c
.DEFAULT_GOAL := help

# The steps of `start` must run in order, even under `make -j`.
.NOTPARALLEL:

GRADLE := ./gradlew --console=plain

PROTOC_GEN_DOC_IMAGE ?= pseudomuto/protoc-gen-doc

.PHONY: help
help: ## List the available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | \
		awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-16s\033[0m %s\n", $$1, $$2}'

.PHONY: install
install: ## Install the web app's npm dependencies (Gradle downloads the Java ones as it builds)
	cd web-app && npm install

.PHONY: lint
lint: ## Format the Java code (Spotless), and fix what ESLint can fix in the web app
	$(GRADLE) spotlessApply
	cd web-app && npm run lint:fix

.PHONY: build
build: ## Compile every project (the gRPC code from proto/ included) and package the services, without tests
	$(GRADLE) assemble
	cd web-app && npm run build

.PHONY: test
test: ## Run every test with its coverage check: the integration tests need Docker (Testcontainers)
	$(GRADLE) check
	cd web-app && npm run test:coverage

.PHONY: openapi
openapi: ## Write the gateway's OpenAPI document to api-gateway/openapi.json and regenerate the web app's API types
	$(GRADLE) :api-gateway:integrationTest --tests '*.OpenApiDocumentE2eIT' -Popenapi.update=true
	cd web-app && npm run codegen

.PHONY: web-dev
web-dev: ## Run the web app's dev server on http://localhost:5173, with /api forwarded to the gateway on :3000
	cd web-app && npm run dev

.PHONY: docker-build
docker-build: ## Build the Docker images
	docker compose build

.PHONY: docker-start
docker-start: ## Start all containers with Docker Compose (the web app on http://localhost:8080)
	docker compose up

.PHONY: docker-teardown
docker-teardown: ## Stop and remove the containers
	docker compose down

.PHONY: start
start: install lint build docker-build docker-start ## Install, lint, build, then run everything in Docker

.PHONY: proto-docs
proto-docs: ## Generate docs/proto/docs.md from the .proto files
	docker run --rm \
		-v "$(CURDIR)/docs/proto:/out" \
		-v "$(CURDIR)/proto/src/main/proto:/protos" \
		$(PROTOC_GEN_DOC_IMAGE) --doc_opt=markdown,docs.md

.PHONY: jwt-secret
jwt-secret: ## Print a random secret for the JWT_*_SECRET variables (the gateway needs 32 bytes or more)
	@openssl rand -base64 48
