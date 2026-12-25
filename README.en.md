# Smart Delivery Dispatch

[Português](README.md)

A Java 21 delivery dispatch backend with PostgreSQL and a React mobile prototype. [Stage 2](docs/progress.md) adds configurable parallel offers, deadline recovery, and concurrency tests across two backend processes. The default Compose stack provides the health endpoints and simulated mobile UI. Enable the local `demo` profile for the business API.

<img src="docs/images/mobile-preview.png" alt="Simulated mobile offer, countdown, map and accept and decline buttons" width="320" />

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

`make up` creates `.env` from `.env.example` when needed, builds the images and waits until all three services are healthy. `make down` preserves the named PostgreSQL volume.

| Local endpoint | Default port | Check |
|---|---:|---|
| Backend | 8088 | `/actuator/health` returns `UP` |
| Mobile prototype | 8089 | `/healthz` returns `ok` |
| PostgreSQL | 5432 | `docker compose ps` reports healthy |

Set `APP_PORT`, `WEB_PORT` or `POSTGRES_PORT` in `.env` if a port is busy. If startup fails, run `docker compose ps` and `docker compose logs --tail=200`. The first build needs access to Docker Hub, Maven Central and npm. See [.env.example](.env.example) for local settings.

## Delivery workflow

The [HTTP walkthrough](docs/demo.md) registers a driver, creates a synthetic São Paulo order, accepts the persisted offer, confirms pickup, completes the delivery, restarts the backend and replays completion. It includes Bash and PowerShell commands. The initial selection uses online status, vehicle and active delivery capacity, with UUID ordering for determinism.

The demo defaults to one offer per round. See [round configuration and concurrency checks](docs/demo.md#dispatch-rounds-and-concurrency) to exercise up to three parallel offers.

The mobile prototype renders a simulated offer, countdown, pickup and completion using in-memory React state. The backend persists the API workflow in PostgreSQL.

## Checks

```bash
make verify         # Java 21, Maven Wrapper and PostgreSQL via Testcontainers
make verify-docker  # same backend checks in the pinned Maven image
make verify-web     # React tests and production build in the pinned Node image
make verify-all     # backend and frontend checks
```

In PowerShell use `wsl.exe -d Ubuntu -- make -C /mnt/c/projeto/smart-delivery-dispatch verify-all`. Integration tests use disposable PostgreSQL containers. See the [progress log](docs/progress.md) for observed results and [ADRs](docs/adr/) for design decisions.
