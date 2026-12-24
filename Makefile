SHELL := /bin/bash
.DEFAULT_GOAL := help

COMPOSE ?= docker compose
MAVEN_IMAGE ?= maven:3.9.16-eclipse-temurin-21
MAVEN_CACHE_VOLUME ?= smart-delivery-dispatch-maven-cache

-include .env
APP_PORT ?= 8088

.PHONY: help env up down ps logs health build verify verify-docker

help: ## Lista os comandos disponíveis
	@echo "Smart Delivery Dispatch — comandos:"
	@echo "  make up            Cria .env se faltar, constrói a imagem e sobe Postgres + backend"
	@echo "  make down          Para e remove contêineres/rede; preserva o volume do PostgreSQL"
	@echo "  make ps            Mostra o estado dos contêineres"
	@echo "  make logs          Acompanha os logs"
	@echo "  make health        Consulta http://127.0.0.1:$(APP_PORT)/actuator/health"
	@echo "  make build         Constrói somente a imagem do backend"
	@echo "  make verify        Executa ./mvnw verify no WSL/host (requer JDK 21 e Docker)"
	@echo "  make verify-docker Executa o Maven Wrapper com verify em contêiner (requer somente Docker)"

env: .env ## Garante o arquivo .env local
	@true

.env:
	@cp .env.example .env
	@echo "Criado .env a partir de .env.example (arquivo ignorado pelo Git)."

up: .env
	$(COMPOSE) up -d --build --wait --wait-timeout 180
	@echo "API: http://127.0.0.1:$(APP_PORT)/actuator/health"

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

build: .env
	$(COMPOSE) build backend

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
