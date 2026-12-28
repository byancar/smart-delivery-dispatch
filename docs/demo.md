# Transactional demo

Run the `demo` profile with Compose on loopback. The script registers a synthetic driver and order, then confirms pickup and delivery. With `--restart`, it restarts the backend before replaying completion with the original key. Use a local demo environment with one bicycle driver at a time.

## Bash on Ubuntu

From the repository root with Docker, Make, Python 3 and OpenSSL available:

```bash
export SPRING_PROFILES_ACTIVE=demo
export DEMO_OPERATOR_TOKEN="$(openssl rand -hex 32)"
make up
python3 scripts/demo.py --restart
make down
```

Pass `--port 18080` if you set `APP_PORT=18080`. Generate the credential once per session and retain it while the backend and script are running. Compose publishes the ports on `127.0.0.1`.

## PowerShell on Windows 11

If Docker runs in Ubuntu, use the following command and run the Bash block inside WSL. `ubuntu` is an optional shortcut on the user PATH.

```powershell
Set-Location C:\projeto\smart-delivery-dispatch
wsl.exe -d Ubuntu
```

If Docker Compose and Python are available directly in Windows:

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
$env:SPRING_PROFILES_ACTIVE = 'demo'
$env:DEMO_OPERATOR_TOKEN = ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N'))
docker compose up -d --build --wait
py -3 scripts/demo.py --restart
docker compose down
```

## API and troubleshooting

- OpenAPI is available at `http://127.0.0.1:8088/v3/api-docs`. Business endpoints use the `/api/v1` prefix.
- Send `Authorization: Bearer <token>`. The operator credential registers drivers, creates orders, cancels deliveries and reads their status. Registration receives a `vehicle` and a randomly generated `token` chosen by the operator. Send this token when setting driver availability, reading offers, accepting, rejecting, withdrawing, picking up or completing a delivery. Drivers can read their own offers and deliveries assigned to them.
- Send `Idempotency-Key` with each command. Keys are scoped to the actor and operation. A replay returns the stored status and response. Reusing a key for a different body or resource returns HTTP 409. An expired offer returns 410.
- A cancellation after pickup commits a `MANUAL_SUPPORT_REQUESTED` history entry and a `DeliveryManualSupportRequested` outbox event once per delivery. The delivery stays `PICKED_UP` and the API returns HTTP 409 with code `MANUAL_SUPPORT_REQUIRED`. A replay with the same key returns the stored conflict response.
- Dispatch errors include `code`, `description`, and `traceId`. Supply enum names as strings and use a `readyAt` value that fits PostgreSQL's timestamp range. Invalid values return HTTP 400.
- If an offer fails to arrive, check API health, driver availability and vehicle compatibility. Existing orders retain their delivery ID. Generate a fresh `orderId` for each demo.
- The mobile prototype runs its own simulation. Use the terminal script to follow persisted state. The integration test checks PostgreSQL history and outbox after restart.

## Dispatch rounds and concurrency

| Setting | Default | Effect |
|---|---:|---|
| `DEMO_PARALLEL_OFFERS` | 1 | Offers per round, from 1 to 3 |
| `DEMO_OFFER_SECONDS` | 20 | Shared offer lifetime for each round, from 1 to 300 seconds |
| `DEMO_POLL_MS` | 1000 | Delay between worker polls in milliseconds |

Set these variables in the shell that launches Compose or in its local `.env`. Keep the same configuration across replicas. The walkthrough uses a single driver and works with the defaults. The concurrency suite runs the packaged application in two separate JVMs on random ports against the same disposable PostgreSQL container.

Bash:

```bash
cd backend
./mvnw --batch-mode --no-transfer-progress -Dit.test=DispatchConcurrencyIT verify
```

PowerShell with Ubuntu on WSL:

```powershell
wsl.exe -d Ubuntu --cd /mnt/c/projeto/smart-delivery-dispatch/backend -- ./mvnw --batch-mode --no-transfer-progress -Dit.test=DispatchConcurrencyIT verify
```

The suite covers competing accepts, replay and key reuse, expiry during acceptance, and offer creation while a candidate is locked. It exercises recovery with expired deadlines committed before startup and with the commit delayed until both replicas start. It also covers cancellation racing acceptance, concurrent manual support requests after pickup, and structured HTTP 400 responses for invalid dates and numeric enums.
