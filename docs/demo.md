# Transactional demo

Run the `demo` profile with Compose on loopback. The script registers a synthetic driver and order, opens a session, sends a fresh synthetic GPS fix, then confirms pickup and delivery. With `--restart`, it restarts the backend before replaying completion with the original key. Use a local demo environment with one bicycle driver at a time. Stage 3 requires the bundled Redis service; no GPS means no offer, regardless of how many drivers are online.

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
- Send `PUT /api/v1/drivers/me/availability` with `{"online":true}` and keep the returned `sessionId`. Then send `PUT /api/v1/drivers/me/location` with `sessionId`, `sequence`, `capturedAt`, `lat` and `lon`. A fresh accepted fix returns HTTP 202 with `applied:true` and `outcome:ACCEPTED`. A stale fix (over 30 seconds), a clock more than 5 seconds in the future, an old session, a lower or duplicate sequence returns HTTP 202 with `applied:false` and an explicit `outcome`; it does not replace the newest position or renew its capture time.
- Location validity is checked again when candidates are selected. Only the current online session counts, and the vehicle, capacity and prior-attempt rules still come from PostgreSQL. Availability and location return HTTP 503 with `LOCATION_INDEX_UNAVAILABLE` if Redis cannot be reached.
- The operator can read `GET /api/v1/dispatch/{deliveryId}/decisions`. It returns the persisted attempts in chronological order, the radius, outcome, candidate exclusions, rank, score, inputs and each weighted contribution. It also returns the active weights and weights version. Driver credentials receive HTTP 403 on this route.
- A cancellation after pickup commits a `MANUAL_SUPPORT_REQUESTED` history entry and a `DeliveryManualSupportRequested` outbox event once per delivery. The delivery stays `PICKED_UP` and the API returns HTTP 409 with code `MANUAL_SUPPORT_REQUIRED`. A replay with the same key returns the stored conflict response.
- Dispatch errors include `code`, `description`, and `traceId`. Supply enum names as strings and use a `readyAt` value that fits PostgreSQL's timestamp range. Invalid values return HTTP 400.
- If an offer fails to arrive, check API health, driver availability, vehicle compatibility, a fresh location for the current session, and `GET /dispatch/{id}/decisions`. Existing orders retain their delivery ID. Generate a fresh `orderId` for each demo.
- The mobile prototype runs its own simulation. Use the terminal scripts to follow persisted state. The integration test checks PostgreSQL history and outbox after restart.

## Location and ranking demo (C → B → A)

The reference scenario starts with a 2 km search radius so that all three candidates are in the first round. The script creates three motorcycles north of the pickup point at 300, 800 and 1200 metres, with the default simulated speed of 30 km/h and a `readyAt` five minutes in the future. It rejects C, rejects B, accepts A, and completes the delivery.

In the WSL/Ubuntu shell:

```bash
cd /mnt/c/projeto/smart-delivery-dispatch
export SPRING_PROFILES_ACTIVE=demo
export DEMO_OPERATOR_TOKEN="$(openssl rand -hex 32)"
export DEMO_INITIAL_RADIUS_M=2000
make up
python3 scripts/location_demo.py
make down
```

If the stack is already running with another profile or radius, export the values and run `docker compose up -d --wait` to recreate the backend before running the script. The expected first-round output is:

```text
round=1 radius=2000m ranking=C > B > A
  * C score=0.7166 (totalTime=0.3321, synchrony=0.2069, emptyDistance=0.1275, idle=0.0001, route=0.0500)
    B score=0.7108 (totalTime=0.3321, synchrony=0.1936, emptyDistance=0.1350, idle=0.0001, route=0.0500)
    A score=0.7035 (totalTime=0.3321, synchrony=0.1769, emptyDistance=0.1444, idle=0.0001, route=0.0500)
round=2 radius=2000m ranking=B > A
round=3 radius=2000m ranking=A
```

C is the furthest candidate, but its pickup ETA is closest to the 300-second preparation time, so its synchrony contribution is larger. B beats A for the same reason. Actual API scores drift slightly as preparation remaining and idle time elapse; the order is stable. The exact section 7 inputs are fixed in the pure simulator below.

## Seeded reference simulator

The standalone simulator is a separate process that uses the same pure score function as dispatch and a controllable clock. It needs neither Docker nor the API:

```bash
cd backend
./mvnw --batch-mode --no-transfer-progress -DskipTests compile
java -cp target/classes com.smartdelivery.dispatch.simulator.controller.SimulationCli --seed 42
```

PowerShell calling WSL:

```powershell
wsl.exe -d Ubuntu --cd /mnt/c/projeto/smart-delivery-dispatch/backend -- bash -lc './mvnw --batch-mode --no-transfer-progress -DskipTests compile && java -cp target/classes com.smartdelivery.dispatch.simulator.controller.SimulationCli --seed 42'
```

The reference run prints C 0.794167, B 0.718333 and A 0.651042 (full double-precision values are used for sorting and the displayed values are rounded to six places), rejects C and B with simulated five-second decisions, offers A and ends `ASSIGNED` at `12:00:15Z`. `--initial-radius 1000` starts with B and A and adds C only after the radius expands; `--seed` changes stable identifiers, not the reference ranking. `DispatchSimulatorTest` also advances the `SimulationClock` through an offer expiry and an all-rejected scenario that reaches the 120-second deadline.

## Dispatch rounds and concurrency

| Setting | Default | Effect |
|---|---:|---|
| `DEMO_PARALLEL_OFFERS` | 1 | Offers per round, from 1 to 3 |
| `DEMO_OFFER_SECONDS` | 20 | Shared offer lifetime for each round, from 1 to 300 seconds |
| `DEMO_POLL_MS` | 1000 | Delay between worker polls in milliseconds |
| `DEMO_INITIAL_RADIUS_M` | 1000 | Radius persisted on a new delivery; must be one of the configured radii |
| `DEMO_SEARCH_RADII_M` | `1000,2000,3000,5000,8000` | Comma-separated ascending radius ladder in metres |
| `DEMO_SEARCH_WINDOW_SECONDS` | 120 | Maximum search duration, measured from delivery creation |
| `DEMO_RETRY_SECONDS` | 5 | Delay before retrying an empty or technically unavailable radius |
| `DEMO_MAX_CANDIDATES` | 30 | Maximum eligible candidates scored per pass, nearest first |
| `DEMO_LOCATION_MAX_AGE_SECONDS` | 30 | Maximum age of an accepted GPS capture |
| `DEMO_LOCATION_FUTURE_SKEW_SECONDS` | 5 | Maximum accepted clock skew into the future |
| `DEMO_BICYCLE_SPEED_KMH` | 15 | Simulated average speed for bicycles |
| `DEMO_MOTORCYCLE_SPEED_KMH` | 30 | Simulated average speed for motorcycles |
| `DEMO_CAR_SPEED_KMH` | 30 | Simulated average speed for cars |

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

The Stage 3 suite can be run alone against disposable PostgreSQL and Redis containers:

```bash
cd backend
./mvnw --batch-mode --no-transfer-progress -Dit.test=LocationSelectionIT verify
```

It covers C → B → A through real GPS writes and decisions, stale/out-of-order/old-session fixes that leave the accepted sequence untouched, radius expansion, the empty-search deadline, and a Redis pause that produces an `INDEX_UNAVAILABLE` technical retry without advancing the radius. Redis AOF is enabled in Compose; `docker compose restart redis` is safe for delivery and deadline state because PostgreSQL remains authoritative, and fresh GPS recreates the ephemeral index.

## Kafka messaging and recovery

Set the same local operator token used by the demo in this shell. Copy .env.example to .env if needed.

Bash:

```bash
export DEMO_OPERATOR_TOKEN="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
export DEMO_INITIAL_RADIUS_M=2000
docker compose -f compose.yaml -f compose.messaging.yaml up -d --build --wait
python3 scripts/location_demo.py --port 8088
curl -N -H "Authorization: Bearer $DEMO_OPERATOR_TOKEN" http://127.0.0.1:8088/api/v1/events
```

PowerShell (Docker with Compose and Python on PATH):

```powershell
$env:DEMO_OPERATOR_TOKEN = python -c "import secrets; print(secrets.token_urlsafe(32))"
$env:DEMO_INITIAL_RADIUS_M = '2000'
docker compose -f compose.yaml -f compose.messaging.yaml up -d --build --wait
python scripts/location_demo.py --port 8088
curl.exe -N -H "Authorization: Bearer $env:DEMO_OPERATOR_TOKEN" http://127.0.0.1:8088/api/v1/events
```

Keep the stream running in one terminal and run the location or delivery demo in another with the same token. Fetch GET /api/v1/dispatch/snapshot after each ready event. Refresh the delivery on delivery-changed notices. The stream starts from the current notification position at each connection.

Run T7–T10 and the SSE reconnect scenario with:

```bash
cd backend
./mvnw --batch-mode --no-transfer-progress -Dit.test=MessagingResilienceIT verify
```

From PowerShell at the repository root:

```powershell
wsl.exe -d Ubuntu --cd /mnt/c/projeto/smart-delivery-dispatch/backend -- ./mvnw --batch-mode --no-transfer-progress -Dit.test=MessagingResilienceIT verify
```

To reproduce a broker outage manually, create a pending offer with the demo API, then pause Kafka before accepting it. Resume Kafka before starting the next GPS fix.

```text
docker compose -f compose.yaml -f compose.messaging.yaml pause kafka
docker compose -f compose.yaml -f compose.messaging.yaml unpause kafka
```

Use /actuator/metrics/dispatch.outbox.pending and /actuator/metrics/dispatch.outbox.oldest.seconds to watch the drain. Find the Kafka lag meter under /actuator/metrics. To exercise Redis recovery, restart Redis using the same Compose files after the last fix has expired, then submit a fresh fix.

The failed topics are delivery.events.DLT and driver.location.updated.DLT. Inspect a chosen partition and offset with the broker CLI, then send the corrected original envelope to the original topic. Preserve the key and eventId. Replaying an expired location still follows the normal freshness policy.

```text
docker compose -f compose.yaml -f compose.messaging.yaml exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic delivery.events.DLT --partition 0 --offset 0 --max-messages 1 --timeout-ms 10000 --property print.key=true --property 'key.separator=|'
docker compose -f compose.yaml -f compose.messaging.yaml exec kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic delivery.events --property parse.key=true --property 'key.separator=|'
```

Paste one line in the form deliveryId|{original JSON envelope with any required correction}, then close the producer input. Run Compose down with both files to stop the stack and preserve its volumes.
