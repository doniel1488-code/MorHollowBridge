# MorHollowBridge

Paper 1.21.11 plugin, Java 21. Connects a Paper server to MorHollow Core over authenticated HTTP.

## Included

- Periodic server heartbeat via `POST /v1/status`.
- Minecraft-to-Core public chat relay via `POST /v1/chat` (disabled by default).
- Discord account-link request via `POST /v1/link`.
- `/mhbridge` status command.
- `/mhlink <code>` account-link command; requires MorHollowAuth and an authenticated player.
- Bounded HTTP worker queue, request timeouts, response-size limit, and no secret logging.

## Configuration

Set `bridge-secret` to a 32-400 character URL-safe secret shared with MorHollow Core.

For local testing, leave `bridge-url` empty and set `bridge-port`; the plugin uses
`http://127.0.0.1:<port>/v1`.

For a remote Core endpoint, set `bridge-url` to an HTTPS URL ending in `/v1`.
Remote plain HTTP is intentionally rejected.

## Core API contract

Requests use `Authorization: Bearer <secret>` and
`application/x-www-form-urlencoded`.

- `status`: `online`, `max`, `version`, `online_mode`
- `chat`: `uuid`, `nick`, `message`
- `link`: `uuid`, `nick`, `code`, `online_mode`

A 2xx response is treated as accepted. This plugin does not interpret response bodies.
Incoming Discord-to-Minecraft polling is intentionally not enabled because the existing
repository did not contain a documented response schema for `/poll`.

## Build

Requires JDK 21 and Gradle:

```powershell
gradle clean build
```

Paper API is compileOnly; deploy `build/libs/MorHollowBridge-0.2.1.jar`.
