# ADR 0002 — Simulated mobile frontend bootstrap

[Português](0002-bootstrap-frontend-mobile.md)

Accepted on 2026-12-24 as an addition to Stage 0.

## Context

The user requested a simple frontend that simulates a phone. At that point the backend exposed health checks and the operational dashboard was planned for Stage 5.

## Decision

Use React 19, TypeScript 5.9 and Vite 8 with Node 24.15.0 and a versioned npm lockfile. Render the driver interface in a phone frame on desktop and full screen on mobile. Model availability, countdown, acceptance, rejection, expiry, pickup, completion and tabs in React state. Use an illustrative SVG map and identify the data as synthetic.

Serve the Vite build with pinned Nginx 1.30.9 Alpine on loopback port 8089 and offer a `/healthz` check. Verify with Vitest, Testing Library and jsdom through `make verify-web` and the frontend CI job.

## Alternatives

Static HTML or a phone frame without state would omit the interaction and the build and testing workflow. A component library would add dependencies for one demo screen. Bringing forward Leaflet and SSE would require API and location data from later stages.

## Consequences

The prototype is available through the same Compose stack. Its state resets when reloaded and the map works offline. Real map data, API wiring and SSE can be added as those features are implemented.
