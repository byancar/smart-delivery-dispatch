# Smart Delivery Dispatch

[Português](README.md)

A Java 21 delivery dispatch backend with PostgreSQL, Redis and a React mobile prototype. [Stage 3](docs/progress.md) adds session- and sequence-validated GPS ingestion, a Redis GEO index, explainable scoring, persisted decision audits, a bounded radius search and a deterministic simulator. Stage 2 keeps configurable parallel offers and deadline recovery. The default Compose stack provides the health endpoints and simulated mobile UI; enable the local `demo` profile for the business API.

<img src="docs/images/mobile-preview.png" alt="Simulated mobile offer, countdown, map and accept and decline buttons" width="320" />

Stage 4 adds an optional Kafka profile with asynchronous GPS ingestion and SSE notifications. See the [messaging walkthrough](docs/demo.md#kafka-messaging-and-recovery) for startup and recovery commands.

## Start and stop

Use Docker Engine and the Compose plugin. Make and curl provide shortcuts. On Windows 11, Ubuntu in WSL 2 can run the same commands. JDK 21 is required for the Maven Wrapper on the host. Docker-based checks use pinned Maven and Node images.

```bash
make up
make health
make health-web
make down
```

```powershell
wsl.exe -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch up
wsl.exe -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch health
wsl.exe -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch health-web
wsl.exe -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch down
```

`make up` creates `.env` from [.env.example](.env.example) when needed, builds the images and waits until PostgreSQL, Redis, backend and frontend are healthy. `make down` preserves the named PostgreSQL and Redis volumes.

| Local endpoint | Default port | Check |
|---|---:|---|
| Backend | 8088 | `/actuator/health` returns `UP` |
| Mobile prototype | 8089 | `/healthz` returns `ok` |
| PostgreSQL | 5432 | `docker compose ps` reports healthy |
| Redis | 6379 | `docker compose ps` reports healthy; the backend uses `redis:6379` internally |

Set `APP_PORT`, `WEB_PORT`, `POSTGRES_PORT` or `REDIS_PORT` in `.env` if a port is busy. If startup fails, run `docker compose ps` and `docker compose logs --tail=200`. The first build needs access to Docker Hub, Maven Central and npm. See [.env.example](.env.example) for local settings.

## Delivery workflow

The [HTTP walkthrough](docs/demo.md) registers a driver, opens an online session, sends a synthetic São Paulo GPS fix, creates an order, accepts the persisted offer, confirms pickup, completes the delivery, restarts the backend and replays completion. It includes Bash and PowerShell commands.

An online driver is not a candidate without a fresh fix for the current session. The location endpoint accepts `sessionId`, an increasing `sequence`, `capturedAt`, `lat` and `lon`. Captures older than 30 seconds or more than 5 seconds in the future are ignored; so are duplicate or out-of-order sequences and a replaced session. Redis retains valid positions by city and the selector rechecks them against PostgreSQL. `GET /api/v1/dispatch/{id}/decisions` is operator-only and exposes attempts, radius, exclusions, ranks, scores and each weighted contribution. See [round and location settings](docs/demo.md#dispatch-rounds-and-concurrency), [the C → B → A demo](docs/demo.md#location-and-ranking-demo-c--b--a), [ADR 0004](docs/adr/0004-concurrent-dispatch.md) and [ADR 0005](docs/adr/0005-location-ranking.md).

The search ladder is 1, 2, 3, 5 and 8 km, starting at the persisted radius. It stops creating searches at 120 seconds, advances the radius when a local area is exhausted, and records a technical retry when Redis is unavailable instead of calling the area empty. The pure `score-v1` weights are total time 0.40, synchrony 0.25, empty distance 0.15, idle 0.15 and route 0.05. The Stage 3 route estimator is deterministic and local: Haversine distance with configurable speed per vehicle.

The demo defaults to one offer per round. Set `DEMO_PARALLEL_OFFERS` from 1 to 3 to test contention. The mobile prototype still renders a simulated offer, countdown, pickup and completion using in-memory React state; only the backend API persists the workflow.

## Seeded reference simulator

The standalone Java simulator uses the same pure score function as dispatch, a controllable clock and a seed for stable identifiers. It needs neither Docker nor the API:

```bash
cd backend
./mvnw --batch-mode --no-transfer-progress -DskipTests compile
java -cp target/classes com.smartdelivery.dispatch.simulator.controller.SimulationCli --seed 42
```

The reference run prints C 0.794167, B 0.718333 and A 0.651042, rejects C and B after simulated five-second decisions, offers A and ends `ASSIGNED`. `--initial-radius 1000` demonstrates radius expansion. Unit tests also advance the simulation clock through an expired offer and an all-rejected 120-second window. See [the full walkthrough](docs/demo.md#seeded-reference-simulator).

## Checks

```bash
make verify         # Java 21, Maven Wrapper, PostgreSQL and Redis via Testcontainers
make verify-docker  # same backend checks in the pinned Maven image
make verify-web     # React tests and production build in the pinned Node image
make verify-all     # backend and frontend checks
```

In PowerShell use `wsl.exe -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch verify-all`. Integration tests use disposable PostgreSQL 17.6 and Redis 7.4.12 containers. The local Stage 3 run passed **33 backend tests** (11 unit and 22 integration) and **six frontend tests**, plus the production build. Coverage includes T1–T6 with two backend processes, the C → B → A API flow, stale/out-of-order/old-session fixes, radius expansion, the empty-search deadline and a Redis pause that produces a technical retry. See the [progress log](docs/progress.md) for observed results and [ADRs](docs/adr/) for design decisions.
