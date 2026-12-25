# ADR 0001 — Executable foundation with Spring Boot, PostgreSQL and Compose

[Português](0001-fundacao-executavel.md)

Accepted on 2026-12-24 for Stage 0.

## Context

The project needs a reproducible Java 21 backend with PostgreSQL, migrations, health checks, isolated tests and CI. Docker Engine runs in Ubuntu on WSL 2. Host ports 8080 and 8081 were already in use.

## Decision

Build a modular Spring Boot 3.5.16 monolith with Actuator, Flyway and JDBC. Pin PostgreSQL 17.6 Alpine, Maven 3.9.16 with Temurin 21 and the Temurin 21 runtime. Use the binary Maven Wrapper 3.3.4 and run the backend container as the unprivileged `app` user.

Compose publishes the backend on loopback port 8088 and PostgreSQL on loopback port 5432 by default. Use a named PostgreSQL volume and local settings in ignored `.env`. Apply the initial Flyway schema with the partial unique indexes. Verify with real, disposable PostgreSQL through Testcontainers and in GitHub Actions on Ubuntu 24.04 and Java 21.

## Alternatives

H2 would miss PostgreSQL-specific types and constraints. Sharing the Compose database with tests would couple tests to development data. Running the app solely through Maven would require a host JDK for normal startup. Introducing Redis, Kafka and the operational dashboard at this point would add infrastructure before the delivery workflow could use it.

## Consequences

The initial run downloads images and dependencies. Integration tests require Docker. `make down` preserves the named data volume. Changing PostgreSQL initialization variables after creating the volume requires updating the existing database credentials separately. The Stage 0 schema provides the foundation for the Stage 1 HTTP flow.
