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

help: ## Lista os comandos disponíveis
	@echo "Smart Delivery Dispatch — comandos:"
	@echo "  make up            Cria .env se faltar, constrói as imagens e sobe Postgres + backend + frontend"
	@echo "  make down          Para e remove contêineres/rede; preserva o volume do PostgreSQL"
	@echo "  make ps            Mostra o estado dos contêineres"
	@echo "  make logs          Acompanha os logs"
	@echo "  make health        Consulta http://127.0.0.1:$(APP_PORT)/actuator/health"
	@echo "  make health-web    Consulta http://127.0.0.1:$(WEB_PORT)/healthz"
	@echo "  make build         Constrói as imagens do backend e do frontend"
	@echo "  make build-backend Constrói somente a imagem do backend"
	@echo "  make build-frontend Constrói somente a imagem do frontend"
	@echo "  make verify        Executa ./mvnw verify no WSL/host (requer JDK 21 e Docker)"
	@echo "  make verify-docker Executa o Maven Wrapper com verify em contêiner (requer somente Docker)"
	@echo "  make verify-web    Executa testes e build do frontend em contêiner Node"
	@echo "  make verify-all    Executa make verify e make verify-web"

env: .env ## Garante o arquivo .env local
	@true

.env:
	@cp .env.example .env
	@echo "Criado .env a partir de .env.example (arquivo ignorado pelo Git)."

up: .env
	$(COMPOSE) up -d --build --wait --wait-timeout 180
	@echo "API: http://127.0.0.1:$(APP_PORT)/actuator/health"
	@echo "App mobile: http://127.0.0.1:$(WEB_PORT)"

down: .env
	$(COMPOSE) down
	@echo "Contêineres e rede removidos; o volume smart-delivery-dispatch-postgres-data foi preservado."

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
