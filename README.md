# Rate Limiter Gateway

[![CI](https://github.com/yashaswini-tdr/RateLimiter_Gateway/actions/workflows/ci.yml/badge.svg)](https://github.com/yashaswini-tdr/RateLimiter_Gateway/actions/workflows/ci.yml)

A small API gateway built with Spring Boot. It checks who is calling, limits how many requests each client can make, and forwards the allowed ones to a backend service. It uses JWT login and a token bucket stored in Redis, with a separate limit for each role.

```mermaid
flowchart LR
    Client --> Nginx
    Nginx --> G1[Gateway 1]
    Nginx --> G2[Gateway 2]
    Nginx --> G3[Gateway 3]
    G1 & G2 & G3 --> Redis[(Redis)]
    G1 & G2 & G3 --> Products[Product service]
```

The product service is a small sample with three fixed products. It is there to give the gateway something to protect.

## What happens to a request

1. **Nginx** picks one of the three gateway instances.
2. **Login check:** no valid token means `401`.
3. **Rate limit:** no tokens left means `429`. The backend never sees the request.
4. **Forwarding:** `/api/products/1` goes to the product service as `/products/1`, and its answer is returned.

The backend receives the client's verified name and role in `X-User-Name` and `X-User-Role`, not the login token. Anything the caller sends under those names is overwritten. If the backend cannot be reached, the gateway answers `502`. If there is no answer within 5 seconds, it answers `504`. When a backend stops, the first requests can wait about 5 seconds before they fail.

Forwarding uses Spring Cloud Gateway. The limit is applied by a filter in front of every route, so a new route is limited without extra work.

## How the limit works

Each client has a bucket of tokens in Redis.

- A request takes one token. If there is none, the response is `429 Too Many Requests`.
- Tokens come back at a steady rate, up to the bucket's capacity.
- By default a USER bucket holds 10 tokens and gains 10 per minute. An ADMIN bucket holds 50 and gains 50 per minute.

The logic is one Lua script, [`token_bucket.lua`](src/main/resources/scripts/token_bucket.lua). Redis runs a script without running other commands in the middle of it, so two requests cannot both take the last token. The script uses the Redis clock, not the app server's. A bucket's key expires once the bucket would be full again.

## Login and roles

1. `POST /auth/login` checks the username and password and returns a signed token (JWT) that lasts 15 minutes.
2. The client sends it with each request as `Authorization: Bearer <token>`.
3. The app checks the signature, issuer and expiry, then uses the username and role inside the token to pick the bucket and the limit.

The app keeps no login sessions, so any instance with the same secret can check a token. The client's identity never comes from a URL parameter, and changing the role inside a token breaks its signature.

There are two demo accounts, `demo-user` and `demo-admin`, held in memory.

## Why a Lua script

The first version was a fixed-window counter: it read the count from Redis, checked it in Java, then wrote it back with a separate command. Requests arriving together could all read the old count and all be allowed.

`RateLimiterConcurrencyTest` sends 50 simultaneous requests for one client with a limit of 10, and repeats that for 20 rounds. It was run three times on each version, on one laptop with Redis in Docker:

| Version | Allowed per round (limit 10) |
|---|---|
| Separate Redis commands | 45 to 50 |
| Lua token bucket | 10 in every round |

## Run everything with Docker

Copy `.env.example` to `.env` and fill in the three secrets. Then, in PowerShell:

```powershell
docker compose up -d --build --wait
```

This starts Redis, the product service, three gateway instances and Nginx. The API is at `http://localhost:8090`. Only Nginx has an open port, and only on your own computer. `docker compose down` stops it all.

Log in and call the API from a second terminal:

```powershell
$body = @{ username = "demo-user"; password = "<your DEMO_USER_PASSWORD>" } | ConvertTo-Json
$token = (Invoke-RestMethod -Method Post http://localhost:8090/auth/login -ContentType application/json -Body $body).token
Invoke-RestMethod http://localhost:8090/api/products -Headers @{ Authorization = "Bearer $token" }
```

| Endpoint | Token needed | What it does |
|---|---|---|
| `POST /auth/login` | No | Returns a token, or 401 |
| `GET /api/products`, `GET /api/products/{id}` | Yes | Takes one token and forwards the request to the product service |
| `GET /api/test` | Yes | Takes one token. Answered by the gateway itself, for trying the limiter |
| `GET /api/status` | Yes | Shows the tokens left without taking one |

Limited requests get `429` with a `Retry-After` header. Limited endpoints also return `X-RateLimit-Remaining`. In the JSON, `retryAfter` is the time until the next token and `resetIn` is the time until the bucket is full.

The `Dockerfile` has two stages. The first builds the jar with Maven. The second holds only a Java runtime and the jar, and runs as a non-root user. The secrets are passed in when a container starts and are not stored in the image.

## Several instances, one limit

Nginx sends requests to the three instances in turn. The buckets are in Redis, not in the app's memory, so all instances use the same bucket for a client.

```powershell
.\qa\run-shared-limit-test.ps1
```

This sends 45 product requests for one USER at once. In a run on 2026-12-22, each instance answered 15. The bucket held 10 tokens, 10 requests were allowed in total, and the product service's own log showed exactly 10 requests.

If an instance stops, Nginx retries its requests on another one. This was checked with 500 requests while stopping an instance, and again while killing one. No request failed either time.

## Run one instance without Docker

For development. Needs Java 17 and the Redis on port 6380 described under Tests.

```powershell
.\mvnw.cmd spring-boot:run
```

The app is then at `http://localhost:8080`. To try the product route as well, start the sample backend in another terminal with `java sample-backend\ProductServer.java`.

## Settings

Environment variables, which can also go in `.env`:

| Variable | Default | Meaning |
|---|---|---|
| `JWT_SECRET` | none, required | Signs the tokens, at least 32 characters |
| `DEMO_USER_PASSWORD`, `DEMO_ADMIN_PASSWORD` | none, required | Passwords of the demo accounts |
| `REDIS_HOST` | `localhost` | Redis address |
| `REDIS_PORT` | `6379` (`6380` in `.env.example`) | Redis port |
| `PRODUCTS_URL` | `http://localhost:8081` | Address of the product service |

Docker Compose sets the Redis values and `PRODUCTS_URL` itself.

Rate limits, in `src/main/resources/application.yml`:

| Setting | USER | ADMIN | Meaning |
|---|---|---|---|
| `rate-limiter.limits.<role>.capacity` | 10 | 50 | Most tokens a bucket can hold |
| `rate-limiter.limits.<role>.refill-tokens` | 10 | 50 | Tokens added per refill period |
| `rate-limiter.limits.<role>.refill-period-seconds` | 60 | 60 | Length of the refill period |

`auth.token-minutes` (default 15) sets how long a login token lasts.

## Tests

The full list of cases is in the [test plan](qa/TEST_PLAN.md).

**JUnit and REST Assured.** They need a separate Redis on port 6380:

```powershell
docker run -d --name rate-limiter-redis-dev -p 127.0.0.1:6380:6379 redis:7-alpine
.\mvnw.cmd test
```

**Postman.** Start the app, then import `qa/postman/rate-limiter.postman_collection.json` into Postman, or run it from the command line (needs Node.js):

```powershell
.\qa\run-postman.ps1 -BaseUrl http://localhost:8090
```

**JMeter load test.** Start the app, then run this. Maven downloads JMeter the first time.

```powershell
.\qa\run-load-test.ps1 -Port 8090
```

It sends 2,000 requests from 20 threads as one ADMIN client, and fails if more get through than the bucket allows. One run on 2026-12-22, through Nginx to three gateway instances, all on one laptop that was also running other programs:

| Measure | Result |
|---|---|
| Allowed | 54 (at most 54 possible: 50 at the start, plus refill over 5.6 seconds) |
| Limited with 429 | 1,946 |
| Other responses | 0 |
| Throughput | 355 requests per second |
| Response time | median 41 ms, 95th percentile 107 ms |

The speed numbers describe that laptop, not the most the gateway can handle. These requests go to `/api/test`, so they do not include the product service.

**On GitHub.** [GitHub Actions](.github/workflows/ci.yml) runs on every push to `main` and every pull request. One job runs the Java tests. The other starts the whole system in Docker, then runs the shared-limit test and the Postman collection. JMeter is left out, because speeds on shared machines vary too much.

## Known limits

- If Redis is down, requests fail with a server error.
- There is one Nginx and one Redis. If either stops, the API stops.
- There is one sample backend. A request still costs a token if the backend is down.
- The backend trusts the identity headers, so it must only be reachable through the gateway.
- If an instance dies after taking a token but before answering, Nginx's retry takes a second token.
- A token cannot be cancelled before it expires. A role change takes effect at the next login.
- The login endpoint is not rate limited yet, so it does not slow down password guessing.
- The app itself does not provide HTTPS. Tokens and passwords must not be sent over plain HTTP outside your own machine.
