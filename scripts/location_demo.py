#!/usr/bin/env python3
"""Show the reference C -> B -> A ranking through the real demo API.

Run with SPRING_PROFILES_ACTIVE=demo and DEMO_INITIAL_RADIUS_M=2000. The three
drivers use the default 30 km/h simulated motorcycle speed and start two
kilometres around the pickup point, so all of them are in the first radius.
"""

import argparse
import json
import math
import os
import secrets
import time
import uuid
from datetime import datetime, timedelta, timezone
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


from demo import wait_for_location


PICKUP = {"lat": -23.5505, "lon": -46.6333}
DROPOFF = {"lat": -23.5614, "lon": -46.6559}
METERS_PER_DEGREE_LAT = 6_371_000 * math.pi / 180
REFERENCE_DRIVERS = [("C", 1200), ("B", 800), ("A", 300)]


def request(method, path, token=None, body=None, key=None, expected=200):
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if key:
        headers["Idempotency-Key"] = str(key)
    if body is not None:
        headers["Content-Type"] = "application/json"
    req = Request(BASE_URL + path, headers=headers, method=method,
                  data=json.dumps(body).encode() if body is not None else None)
    try:
        with urlopen(req, timeout=5) as response:
            payload = json.load(response)
            if response.status != expected:
                raise SystemExit(f"{method} {path}: expected {expected}, received {response.status}")
            return payload
    except HTTPError as error:
        raise SystemExit(f"{method} {path}: HTTP {error.code} {error.read().decode()}") from None


def wait_for_offer(driver, delivery_id):
    deadline = time.monotonic() + 25
    while time.monotonic() < deadline:
        for offer in request("GET", "/api/v1/drivers/me/offers", driver["token"]):
            if offer["deliveryId"] == delivery_id:
                return offer
        time.sleep(0.2)
    raise SystemExit(f"Timed out waiting for an offer to driver {driver['label']}")


def explain(driver, delivery_id, offer_id):
    report = request("GET", f"/api/v1/dispatch/{delivery_id}/decisions", OPERATOR)
    attempt = next(item for item in reversed(report["attempts"])
                   if item["outcome"] == "OFFERED" and any(c["selected"] for c in item["candidates"]))
    ranked = sorted((c for c in attempt["candidates"] if c["eligible"]), key=lambda c: c["ranking"])
    labels = {item["id"]: item["label"] for item in DRIVERS}
    order = " > ".join(labels[item["driverId"]] for item in ranked)
    print(f"round={attempt['round']} radius={attempt['radiusMeters']}m ranking={order}")
    for item in ranked:
        marker = "*" if item["selected"] else " "
        terms = ", ".join(
            f"{component['term']}={component['contribution']:.4f}"
            for component in item["scoreDetails"]["components"])
        print(f"  {marker} {labels[item['driverId']]} score={item['score']:.4f} ({terms})")
    winner = next(item for item in ranked if item["selected"])
    if winner["driverId"] != driver["id"]:
        raise SystemExit(f"Expected {driver['label']} to receive the next offer, got {labels[winner['driverId']]}")
    if attempt["radiusMeters"] != 2000:
        raise SystemExit("Run the stack with DEMO_INITIAL_RADIUS_M=2000 for the reference scenario")
    return ranked


def main():
    global BASE_URL, OPERATOR, DRIVERS
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8088)
    args = parser.parse_args()
    BASE_URL = f"http://127.0.0.1:{args.port}"
    OPERATOR = os.environ.get("DEMO_OPERATOR_TOKEN")
    if not OPERATOR:
        raise SystemExit("Set DEMO_OPERATOR_TOKEN to the value used to start the demo profile")

    DRIVERS = []
    try:
        for label, meters in REFERENCE_DRIVERS:
            token = secrets.token_urlsafe(32)
            registered = request("POST", "/api/v1/drivers", OPERATOR,
                                 {"vehicle": "MOTORCYCLE", "token": token}, uuid.uuid4(), 201)
            driver = {"id": registered["id"], "label": label, "token": token}
            session = request("PUT", "/api/v1/drivers/me/availability", token,
                              {"online": True}, uuid.uuid4())
            driver["sessionId"] = session["sessionId"]
            DRIVERS.append(driver)
            location = request("PUT", "/api/v1/drivers/me/location", token, {
                "sessionId": driver["sessionId"],
                "sequence": 1,
                "capturedAt": datetime.now(timezone.utc).isoformat(),
                "lat": PICKUP["lat"] + meters / METERS_PER_DEGREE_LAT,
                "lon": PICKUP["lon"],
            }, expected=202)
            if location.get("queued"):
                wait_for_location(request, token, driver["sessionId"], 1)
            elif not location["applied"]:
                raise SystemExit(f"Location for {label} was not accepted: {location}")

        ready_at = datetime.now(timezone.utc) + timedelta(minutes=5)
        delivery = request("POST", "/api/v1/deliveries", OPERATOR, {
            "orderId": str(uuid.uuid4()),
            "pickup": PICKUP,
            "dropoff": DROPOFF,
            "readyAt": ready_at.isoformat(),
            "requiredVehicle": "MOTORCYCLE",
        }, uuid.uuid4(), 201)
        path = f"/api/v1/deliveries/{delivery['id']}"

        for expected in ("C", "B"):
            driver = next(item for item in DRIVERS if item["label"] == expected)
            offer = wait_for_offer(driver, delivery["id"])
            explain(driver, delivery["id"], offer["id"])
            request("POST", f"/api/v1/offers/{offer['id']}/reject", driver["token"], key=uuid.uuid4())

        driver = next(item for item in DRIVERS if item["label"] == "A")
        offer = wait_for_offer(driver, delivery["id"])
        explain(driver, delivery["id"], offer["id"])
        request("POST", f"/api/v1/offers/{offer['id']}/accept", driver["token"], key=uuid.uuid4())
        request("POST", path + "/pickup", driver["token"], key=uuid.uuid4())
        completed = request("POST", path + "/complete", driver["token"], key=uuid.uuid4())
        if completed["status"] != "DELIVERED":
            raise SystemExit(f"Unexpected final status: {completed['status']}")
        print(f"{delivery['id']}: C -> B -> A offers, DELIVERED by A")
    finally:
        for driver in DRIVERS:
            try:
                request("PUT", "/api/v1/drivers/me/availability", driver["token"],
                        {"online": False}, uuid.uuid4())
            except (SystemExit, URLError, TimeoutError, ConnectionError):
                pass


if __name__ == "__main__":
    main()
