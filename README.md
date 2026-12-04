# A2A Task Manager — Spring Boot API (`a2a-spring-boot`)

REST API backend built with **Java 21 LTS**, **Spring Boot 4.2.0**, **PostgreSQL**, and **Spring Data JPA** (`ddl-auto: update`).

## Prerequisites

- **Java:** 21 LTS (`java -version`)
- **Maven:** Wrapper included (`mvnw.cmd` / `mvnw`, Maven `3.9.13`)
- **PostgreSQL:** 14 – 19+ running on `localhost:5432`

## Quick Start

> Always run commands with the working directory set to `spring-boot/` so `spring.config.import: optional:file:.env[.properties]` resolves `.env` inside this repository.

### 1. Create PostgreSQL databases

```powershell
psql -U postgres -f scripts/db-setup.sql
```

### 2. Configure `.env`

Copy `.env.example` to `.env` (save as UTF-8 without BOM) and set your PostgreSQL credentials (`DB_PASSWORD`, `DB_TEST_PASSWORD`):

```powershell
Copy-Item .env.example .env
```

### 3. Run API server

```powershell
.\mvnw.cmd spring-boot:run
```

The API runs at `http://localhost:8080` and automatically updates PostgreSQL tables via Hibernate JPA (`ddl-auto: update`).

## Endpoints

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/tasks` | List tasks (`status`, `priority`, `q`, `page`, `size`) |
| `GET` | `/api/tasks/{id}` | Get task by UUID |
| `POST` | `/api/tasks` | Create task |
| `PUT` | `/api/tasks/{id}` | Update task (`version` optimistic lock) |
| `PATCH` | `/api/tasks/{id}/status` | Update task status (`version` optimistic lock) |
| `DELETE` | `/api/tasks/{id}` | Delete task |
| `POST` | `/api/agent/chat` | Chat with Personal A2A Orchestrator (`LOCAL_UI`) |
| `GET` | `/api/agent/tools` | List available local tools |
| `GET` | `/api/agent/card` | Preview local A2A Agent Card |
| `GET/POST/DELETE` | `/api/agent/memories` | Manage personal memories |
| `GET/POST/PUT/DELETE` | `/api/agent/peers` | Manage registered external peer A2A agents |
| `POST` | `/api/agent/peers/{id}/refresh` | Discover & cache a peer's Agent Card (`{}` JSON body) |
| `GET` | `/.well-known/agent-card.json`, `/.well-known/agent.json` | Public A2A discovery card |
| `POST` | `/a2a` | Inbound A2A JSON-RPC 2.0 gateway |

All validation, domain, optimistic-locking, peer gateway, and database errors return RFC 9457 `ProblemDetail` (`400`, `404`, `409`, `415`, `502`, `503`, `504`) without exposing stack traces, SQL details, or peer credentials.

## Verification

- Unit & WebMvc slice tests (no database required):
  ```powershell
  .\mvnw.cmd test
  ```
- Full verification including PostgreSQL integration test `TaskApiIT` (requires `a2a_test` database and `DB_TEST_PASSWORD` configured):
  ```powershell
  .\mvnw.cmd verify
  ```

## Git Note (Windows)

Before creating the first commit from Windows, ensure `mvnw` has executable mode for Linux/macOS/CI:

```powershell
git add --chmod=+x mvnw
```
