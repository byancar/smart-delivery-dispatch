SHELL := /bin/bash
.DEFAULT_GOAL := help

COMPOSE ?= docker compose
MAVEN_IMAGE ?= maven:3.9.16-eclipse-temurin-21
MAVEN_CACHE_VOLUME ?= smart-delivery-dispatch-maven-cache
NODE_IMAGE ?= node:24.15.0-alpine3.22
NPM_CACHE_VOLUME ?= smart-delivery-dispatch-npm-cache
FRONTEND_NODE_MODULES_VOLUME ?= smart-delivery-dispatch-frontend-node-modules

-include .env
APP_PORT ?= 8088
WEB_PORT ?= 8089

.PHONY: help env up down ps logs health health-web build build-backend build-frontend verify verify-docker verify-web verify-all

help: ## List available commands
	@echo "Smart Delivery Dispatch commands:"
	@echo "  make up            Create .env if missing, build images, and start PostgreSQL, Redis, backend, and frontend"
	@echo "  make down          Stop and remove containers and network while preserving PostgreSQL and Redis data"
	@echo "  make ps            Show container status"
	@echo "  make logs          Follow logs"
	@echo "  make health        Check http://127.0.0.1:$(APP_PORT)/actuator/health"
	@echo "  make health-web    Check http://127.0.0.1:$(WEB_PORT)/healthz"
	@echo "  make build         Build backend and frontend images"
	@echo "  make build-backend Build the backend image"
	@echo "  make build-frontend Build the frontend image"
	@echo "  make verify        Run ./mvnw verify on the host or WSL (requires JDK 21 and Docker)"
	@echo "  make verify-docker Run Maven Wrapper verify in a Docker container"
	@echo "  make verify-web    Test and build the frontend in a Node container"
	@echo "  make verify-all    Run make verify and make verify-web"

env: .env ## Ensure local .env exists
	@true

.env:
	@cp .env.example .env
	@echo "Created .env from .env.example. Git ignores this file."

up: .env
	$(COMPOSE) up -d --build --wait --wait-timeout 180
	@echo "API: http://127.0.0.1:$(APP_PORT)/actuator/health"
	@echo "Mobile app: http://127.0.0.1:$(WEB_PORT)"

down: .env
	$(COMPOSE) down
	@echo "Removed the containers and network. Preserved the local PostgreSQL and Redis volumes."

ps: .env
	$(COMPOSE) ps

logs: .env
	$(COMPOSE) logs -f --tail=200

health: .env
	@curl --fail --silent --show-error "http://127.0.0.1:$(APP_PORT)/actuator/health"
	@echo

health-web: .env
	@curl --fail --silent --show-error "http://127.0.0.1:$(WEB_PORT)/healthz"

build: .env
	$(COMPOSE) build

build-backend: .env
	$(COMPOSE) build backend

build-frontend: .env
	$(COMPOSE) build frontend

verify:
	cd backend && ./mvnw --batch-mode --no-transfer-progress verify

verify-docker:
	docker run --rm \
		-v "$(CURDIR)/backend:/workspace" \
		-v "$(MAVEN_CACHE_VOLUME):/root/.m2" \
		-v /var/run/docker.sock:/var/run/docker.sock \
		--add-host host.docker.internal:host-gateway \
		-e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
		-w /workspace \
		"$(MAVEN_IMAGE)" \
		./mvnw --batch-mode --no-transfer-progress verify

verify-web:
	docker run --rm \
		-v "$(CURDIR)/frontend:/workspace" \
		-v "$(NPM_CACHE_VOLUME):/root/.npm" \
		-v "$(FRONTEND_NODE_MODULES_VOLUME):/workspace/node_modules" \
		-w /workspace \
		"$(NODE_IMAGE)" \
		sh -euc 'npm ci --no-audit --no-fund && npm test && npm run build -- --outDir /tmp/smart-delivery-dist'

verify-all: verify verify-web
