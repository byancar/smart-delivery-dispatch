#!/usr/bin/env python3
"""Exercise the local delivery API with synthetic São Paulo coordinates."""

import argparse
import json
import os
import secrets
import subprocess
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


def request(method, path, token=None, body=None, key=None, expected=200):
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if key:
        headers["Idempotency-Key"] = str(key)
    if body is not None:
        headers["Content-Type"] = "application/json"
    req = Request(base_url + path, headers=headers, method=method,
                  data=json.dumps(body).encode() if body is not None else None)
    try:
        with urlopen(req, timeout=5) as response:
            payload = json.load(response)
            if response.status != expected:
                raise SystemExit(f"{method} {path}: expected {expected}, received {response.status}")
            return payload
    except HTTPError as error:
        raise SystemExit(f"{method} {path}: HTTP {error.code} {error.read().decode()}") from None


def wait_for_location(request_api, token, session_id, sequence):
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        try:
            fix = request_api("GET", "/api/v1/drivers/me/location", token)
            if fix["sessionId"] == session_id and fix["sequence"] == sequence:
                return
        except SystemExit as failure:
            if "HTTP 404" not in str(failure):
                raise
        time.sleep(0.2)
    raise SystemExit("Timed out waiting for Kafka GPS ingestion")


def wait_for_offer(driver, delivery_id):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        for offer in request("GET", "/api/v1/drivers/me/offers", driver):
            if offer["deliveryId"] == delivery_id:
                return offer["id"]
        time.sleep(0.25)
    raise SystemExit("Timed out waiting for this delivery's offer")


def restart_backend():
    subprocess.run(["docker", "compose", "restart", "backend"],
                   cwd=Path(__file__).resolve().parents[1], check=True)
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        try:
            if request("GET", "/actuator/health")["status"] == "UP":
                return
        except (SystemExit, URLError, TimeoutError, ConnectionError):
            pass
        time.sleep(1)
    raise SystemExit("Backend did not become healthy after restart")


def main():
    global base_url
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8088)
    parser.add_argument("--restart", action="store_true", help="restart the Compose backend before replay")
    args = parser.parse_args()
    base_url = f"http://127.0.0.1:{args.port}"
    operator = os.environ.get("DEMO_OPERATOR_TOKEN")
    if not operator:
        raise SystemExit("Set DEMO_OPERATOR_TOKEN to the value used to start the demo profile")

    driver = secrets.token_urlsafe(32)
    request("POST", "/api/v1/drivers", operator, {"vehicle": "BICYCLE", "token": driver}, uuid.uuid4(), 201)
    session = request("PUT", "/api/v1/drivers/me/availability", driver, {"online": True}, uuid.uuid4())
    location = request("PUT", "/api/v1/drivers/me/location", driver, {
        "sessionId": session["sessionId"],
        "sequence": 1,
        "capturedAt": datetime.now(timezone.utc).isoformat(),
        "lat": -23.5505,
        "lon": -46.6333,
    }, expected=202)
    if location.get("queued"):
        wait_for_location(request, driver, session["sessionId"], 1)
    elif not location["applied"]:
        raise SystemExit(f"Location was not accepted: {location}")
    try:
        delivery = request("POST", "/api/v1/deliveries", operator, {
            "orderId": str(uuid.uuid4()),
            "pickup": {"lat": -23.5505, "lon": -46.6333},
            "dropoff": {"lat": -23.5614, "lon": -46.6559},
            "readyAt": datetime.now(timezone.utc).isoformat(),
            "requiredVehicle": "BICYCLE",
        }, uuid.uuid4(), 201)
        path = f"/api/v1/deliveries/{delivery['id']}"
        offer = wait_for_offer(driver, delivery["id"])
        request("POST", f"/api/v1/offers/{offer}/accept", driver, key=uuid.uuid4())
        request("POST", path + "/pickup", driver, key=uuid.uuid4())
        complete_key = uuid.uuid4()
        completed = request("POST", path + "/complete", driver, key=complete_key)
        if args.restart:
            restart_backend()
        replay = request("POST", path + "/complete", driver, key=complete_key)
        snapshot = request("GET", path, operator)
        states = [step["toStatus"] for step in snapshot["history"]]
        if replay != completed or completed["status"] != "DELIVERED" or states != [
                "SEARCHING", "ASSIGNED", "PICKED_UP", "DELIVERED"]:
            raise SystemExit("Unexpected replay, delivery status or history")
        print(f"{delivery['id']}: {' -> '.join(states)}. Idempotent replay verified.")
    finally:
        request("PUT", "/api/v1/drivers/me/availability", driver, {"online": False}, uuid.uuid4())


if __name__ == "__main__":
    main()
