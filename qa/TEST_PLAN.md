# Test plan

## What is tested

| Area | Main risk | Tested with |
|---|---|---|
| Rate limit rules | A client gets more or fewer requests than allowed | JUnit, REST Assured, Postman |
| Many requests at once | Requests slip past the limit together | JUnit (50 at once), JMeter |
| Login | A wrong password works, or an error reveals which names exist | JUnit, REST Assured, Postman |
| Tokens | An edited, unsigned, expired or foreign token is accepted | JUnit |
| Roles | A role gets the wrong limit | JUnit, Postman |
| Forwarding | A blocked request reaches the backend, or the caller fakes an identity | REST Assured, shared-limit script |
| API responses | Wrong status code, header or body | REST Assured, Postman |

## The tools and why each is used

- **JUnit and MockMvc:** quick checks inside the app, with small buckets so refill can be tested in seconds.
- **REST Assured:** real HTTP calls to the app on a free port.
- **Postman and Newman:** the main flows against an app that is already running, such as the Docker container. Good for demos.
- **Shared-limit script:** 45 simultaneous requests through Nginx to three app instances.
- **JMeter:** 20 threads sending 2,000 requests as one client.

## Main test cases

| # | Case | Expected |
|---|---|---|
| 1 | Correct login | 200 and a token |
| 2 | Wrong password, unknown name, or empty login | 401 |
| 3 | Login body is not valid JSON | 400 |
| 4 | No token | 401 with a `WWW-Authenticate` header |
| 5 | Token edited from USER to ADMIN | 401 |
| 6 | Token unsigned, expired, or signed with another key | 401 |
| 7 | Last request within the limit | 200, 0 remaining |
| 8 | First request over the limit | 429 with `Retry-After` |
| 9 | Wait for one token to come back | One request passes, the next gets 429 |
| 10 | One client is limited | Other clients are not affected |
| 11 | New token, or a different `clientId` in the URL | Still limited |
| 12 | 50 requests at once with a limit of 10 | Exactly 10 allowed, in all 20 rounds |
| 13 | JMeter load on one ADMIN client | Never more than 50 plus the tokens refilled during the test, and only 200 or 429 |
| 14 | One client through Nginx to three instances | One shared limit, and all three instances answer |
| 15 | An instance is stopped or killed during traffic (checked by hand) | No failed requests |
| 16 | Forward a request | The backend gets the same method, query and body, and its answer comes back |
| 17 | Requests over the limit, or without a token | The backend receives nothing |
| 18 | Caller sends its own `X-User-Name` or `X-User-Role` | Replaced by the values from the token |
| 19 | Path written as `/%61pi/products` | Still limited |
| 20 | Backend is down, too slow, or returns an error | 502, 504, or the backend's own error |

## Bugs found by testing

| Bug | How it was found | Fix |
|---|---|---|
| The limit of 10 let through 45 to 50 of 50 simultaneous requests | The JUnit concurrency test | One atomic Lua script |

## Not tested yet

- Nginx or Redis failing while the system is running (only starting without Redis was checked, by hand)
- Password guessing: login has no rate limit
- Browser tests: the project has no web pages
