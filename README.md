# HookRelay

A fintech application produces events such as `transfer.completed`, and its customers want to receive them on their own
HTTPS endpoints. Calling those endpoints straight from the application is fragile, because a slow or failing customer
server must neither block the application nor lose an event. HookRelay accepts each event once, publishes it to Kafka
through an outbox, and a delivery service sends it signed to every subscribed URL, retrying failures with backoff and
keeping a log of every attempt that you can read and resend from.

## Quick start

You need Docker with Compose. The demo starts PostgreSQL, Kafka, the three services and a fake customer server.

```bash
docker compose up --build -d     # builds all four images, takes a few minutes the first time
docker compose ps                # wait until all six containers are healthy
bash demo.sh                     # prints DEMO OK when every check passed
docker compose down -v           # stop and delete the data
```

`demo.sh` needs only `bash` and `curl`. It creates two subscriptions for a fresh customer, one pointing at
`demo-receiver`'s `/hook/ok` and one at `/hook/flaky`, then posts one `transfer.completed` event. It shows that:

- `/hook/ok` receives a signed request and the delivery is `DELIVERED` after one attempt.
- `/hook/flaky` answers 500 at first, so its delivery stays `PENDING` and is retried with the demo delays
  `2s,4s,8s,16s,32s`.
- After the script turns the failure switch off, the flaky delivery succeeds on a later attempt, and the attempt history
  shows the 500 followed by the 200.
- Posting the same event again with the same `Idempotency-Key` returns `200` with the original id and creates no third
  delivery.

## Architecture

```mermaid
flowchart LR
    sender["Sender app"] -- "POST /events" --> evt["event-service :8081"]
    admin["Customer admin"] -- "subscriptions" --> sub["subscription-service :8082"]
    evt --> evtdb[("events DB")]
    sub --> subdb[("subscriptions DB")]
    evt -- "outbox relay" --> kafka{{"Kafka<br/>webhook.events"}}
    kafka --> del["delivery-service :8083"]
    del -- "lookup" --> sub
    del --> deldb[("deliveries DB")]
    del -- "signed POST" --> recv["Customer server<br/>(demo-receiver :8090)"]
```

Class, use case, ER, state and sequence diagrams are in [docs/architecture.md](docs/architecture.md).

- Design spec: [docs/superpowers/specs/2026-12-20-webhook-delivery-design.md](docs/superpowers/specs/2026-12-20-webhook-delivery-design.md)
- Implementation plan: [docs/superpowers/plans/2026-12-20-webhook-delivery.md](docs/superpowers/plans/2026-12-20-webhook-delivery.md)

## Status

All nine tasks of the plan are done and covered by tests.

| Task | Scope | Status |
|---|---|---|
| 1 | Maven skeleton, CI, `subscription-service` CRUD with API key auth | Done |
| 2 | URL rules and the internal subscription lookup | Done |
| 3 | `event-service` intake with idempotency | Done |
| 4 | Outbox relay to Kafka | Done |
| 5 | `delivery-service` domain rules (retry policy, signer, delivery state) | Done |
| 6 | Consume events and fan out to deliveries | Done |
| 7 | Poller, signed sending, attempt log | Done |
| 8 | Delivery read API and resend | Done |
| 9 | `demo-receiver`, containers, demo script | Done |

Not built, on purpose: Kubernetes manifests, automatic disabling of endpoints that keep failing, a per-endpoint
concurrency cap, and an OpenAPI or Swagger UI.

## Tech stack

Java 21, Spring Boot 4.2.0 (Web MVC, Data JPA, Validation, Actuator, Kafka), PostgreSQL 17, Flyway, Apache Kafka 4.0.0
in KRaft mode, Testcontainers 2, JUnit, Docker Compose, GitHub Actions. No Lombok and no shared library module.

## API

Every endpoint of `event-service`, `subscription-service` and `delivery-service` except `/actuator/health` needs the
header `X-Api-Key` with the value of `WEBHOOK_API_KEY`. A missing or wrong key gives `401`, and so does a service
started without the variable. The examples use the key from the Compose file, `demo-key`, with the ports published by
`docker compose up`.

### subscription-service (port 8082)

| Method and path | Success | Errors |
|---|---|---|
| `POST /subscriptions` | `201` with `id`, `customerId`, `url`, `eventTypes`, `active`, `secret` | `400` invalid body or URL |
| `GET /subscriptions?customerId=` | `200`, list without `secret` | `400` missing or blank `customerId` |
| `DELETE /subscriptions/{id}` | `204`, sets `active` to false | `404` unknown id |
| `GET /internal/subscriptions?customerId=&eventType=` | `200`, active exact matches as `id`, `url`, `secret` | `400` missing or blank parameter |

`eventTypes` holds 1 to 20 non-blank names of at most 100 characters, matched exactly with no wildcards. `customerId` is
at most 100 characters and `url` at most 2000. By default `url` must be `https` and must not resolve to a loopback,
site-local, link-local or wildcard address; the Compose file sets `WEBHOOK_ALLOW_PRIVATE_URLS=true` so the demo can use
`http://demo-receiver:8090`. The secret is `whsec_` followed by 64 hex characters and appears only in the creation
response and the internal lookup.

```bash
curl -X POST http://localhost:8082/subscriptions \
  -H "X-Api-Key: demo-key" -H "Content-Type: application/json" \
  -d '{"customerId":"cust_42","url":"http://demo-receiver:8090/hook/ok","eventTypes":["transfer.completed"]}'

curl "http://localhost:8082/subscriptions?customerId=cust_42" -H "X-Api-Key: demo-key"

curl -X DELETE http://localhost:8082/subscriptions/<id> -H "X-Api-Key: demo-key"

curl "http://localhost:8082/internal/subscriptions?customerId=cust_42&eventType=transfer.completed" \
  -H "X-Api-Key: demo-key"
```

### event-service (port 8081)

| Method and path | Success | Errors |
|---|---|---|
| `POST /events` | `202` with `{"id"}` for a new key, `200` with the original `{"id"}` for a known key | `400` invalid input |
| `GET /events/{id}` | `200` with `id`, `type`, `customerId`, `payload`, `createdAt`, `published` | `404` unknown id |

`Idempotency-Key` is required, 1 to 255 characters. `type` and `customerId` are non-blank, at most 100 characters.
`payload` must be a JSON object of at most 64 KB. For a known key nothing is stored and the body is not compared with
the original. `published` turns true once the outbox relay has handed the event to Kafka.

```bash
curl -X POST http://localhost:8081/events \
  -H "X-Api-Key: demo-key" -H "Idempotency-Key: transfer-t_1" -H "Content-Type: application/json" \
  -d '{"type":"transfer.completed","customerId":"cust_42","payload":{"transferId":"t_1","amount":"100.00","currency":"EUR"}}'

curl http://localhost:8081/events/<id> -H "X-Api-Key: demo-key"
```

### delivery-service (port 8083)

| Method and path | Success | Errors |
|---|---|---|
| `GET /deliveries?eventId=&customerId=&status=&page=&size=` | `200`, list newest first, without attempts | none for bad paging values, they are clamped |
| `GET /deliveries/{id}` | `200`, the delivery with its `attempts`, oldest first | `404` unknown id |
| `POST /deliveries/{id}/resend` | `200`, the delivery back to `PENDING` | `404` unknown id, `409` if already `PENDING` |

All list filters are optional. `status` is `PENDING`, `DELIVERED` or `DEAD`. `size` defaults to 20 and is limited to 1 to
100, `page` starts at 0. A delivery shows `id`, `eventId`, `subscriptionId`, `customerId`, `eventType`, `url`, `status`,
`attemptCount`, `nextAttemptAt`, `createdAt` and `deliveredAt` once delivered. It never contains the secret or the
payload. `nextAttemptAt` only matters while a delivery is `PENDING`. An attempt has `attemptNumber`, `attemptedAt`,
`responseStatus` (null if no response arrived), `error` and `durationMs`.

Resend works for `DEAD` and `DELIVERED` deliveries. It sets `attemptCount` to 0 and makes the delivery due at once;
earlier attempts stay in the log.

```bash
curl "http://localhost:8083/deliveries?customerId=cust_42&status=DEAD" -H "X-Api-Key: demo-key"

curl http://localhost:8083/deliveries/<id> -H "X-Api-Key: demo-key"

curl -X POST http://localhost:8083/deliveries/<id>/resend -H "X-Api-Key: demo-key"
```

### The webhook your customers receive

```
POST <subscription url>
Content-Type: application/json
X-Webhook-Id: <event id>
X-Webhook-Timestamp: <unix seconds>
X-Webhook-Signature: v1=<hex>

{"id":"<event id>","type":"transfer.completed","createdAt":"...","data":{...payload...}}
```

Any `2xx` answer is a success. Everything else, including redirects (not followed), timeouts (2 s to connect, 5 s in
total) and connection errors, is a failed attempt. A delivery gets at most one more attempt than there are retry delays:
6 with the default `10s,1m,5m,30m,2h`, after which it is `DEAD`.

To verify a request, compute HMAC-SHA256 with the subscription's secret over the timestamp, a dot and the raw body
bytes, write it as lower-case hex and compare it in constant time with the part after `v1=`:

```bash
printf '%s.%s' "$TIMESTAMP" "$RAW_BODY" | openssl dgst -sha256 -hmac "$SECRET"
```

Sign the bytes you received, not a re-serialized body. Use `X-Webhook-Id` to ignore repeats: delivery is at least once.

### demo-receiver (port 8090)

It has no API key check because it plays a customer's server.

| Method and path | Behavior |
|---|---|
| `POST /hook/ok` | Verifies the signature, answers `200`, or `401` if no secret is registered or the signature is wrong |
| `POST /hook/flaky` | Answers `500` while its failure switch is on (the default), otherwise behaves like `/hook/ok` |
| `PUT /admin/secrets/{ok\|flaky}` | Plain-text body with the subscription secret, answers `204` |
| `POST /admin/flaky?fail=true\|false` | Turns the failure switch on or off, answers `204` |

## Configuration

Spring's standard environment variables work for anything in `application.yml`. These are the ones that matter:

| Setting | Used by | Default |
|---|---|---|
| `WEBHOOK_API_KEY` | event, subscription, delivery | empty, which rejects every request |
| `WEBHOOK_ALLOW_PRIVATE_URLS` | subscription | `false` |
| `WEBHOOK_RETRY_DELAYS` | delivery | `10s,1m,5m,30m,2h` |
| `KAFKA_BOOTSTRAP_SERVERS` | event, delivery | `localhost:9092` |
| `SUBSCRIPTION_SERVICE_URL` | delivery | `http://localhost:8082` |
| `SPRING_DATASOURCE_URL` | event, subscription, delivery | `jdbc:postgresql://localhost:5432/events`, `.../subscriptions`, `.../deliveries` |
| `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | event, subscription, delivery | `postgres` and `postgres` |
| `webhook.relay.interval` | event | `1s` |
| `webhook.poller.interval` | delivery | `1s` |

Without Compose, create the databases `events`, `subscriptions` and `deliveries`, start Kafka, and run a module with
`mvn -B -pl <module> spring-boot:run`. Flyway creates the tables on start.

## Build, test and Javadoc

Prerequisites: JDK 21 or newer, Maven 3.9 or newer, and a running Docker daemon, because the integration tests start
real PostgreSQL 17 and Kafka containers through Testcontainers.

```bash
mvn -B verify                              # unit tests (Surefire) and *IT tests (Failsafe), all four modules
mvn -B javadoc:javadoc -Dshow=package      # output in <module>/target/reports/apidocs
```

GitHub Actions runs `mvn -B verify` on every push and pull request.

## Design decisions and known limits

- Each service has its own database and the services share no code. Every service that needs it carries its own small
  `ApiKeyFilter`, and the key is compared in constant time.
- The `events` table is the outbox. A scheduled relay reads up to 100 unpublished rows with `FOR UPDATE SKIP LOCKED`,
  sends each to Kafka and waits for the acknowledgement, then sets `published_at`. A crash between the send and the
  commit publishes an event twice, which delivery tolerates.
- Intake is idempotent through a unique constraint on `idempotency_key`. When two requests race on the same key, the
  loser catches the violation and returns the winner's id.
- Fan-out is at least once: a unique constraint on `(event_id, subscription_id)` with `ON CONFLICT DO NOTHING` makes a
  repeated Kafka message harmless. If the subscription lookup or the insert fails, the consumer retries every 2 s
  without limit instead of skipping the message. A message that can never be parsed is logged and skipped.
- Each delivery row copies the URL, secret, event type and payload it needs, so sending never depends on another
  service.
- The poller claims up to 50 due rows with `FOR UPDATE SKIP LOCKED` and moves their next attempt 60 s ahead as a lease,
  so two instances never send the same delivery at once. Each claimed delivery is sent on its own virtual thread, so
  one hanging endpoint does not delay the others. If an instance dies between sending and recording, the delivery is
  sent again once the lease expires.
- Signatures cover the exact bytes sent, so the receiver must verify the raw body.
- Secrets are stored as plain text in two databases.
- One API key covers everything, including the internal subscription lookup.
- The URL rules run only when a subscription is created. A host that later resolves to a private address is not caught.
- A repeated `Idempotency-Key` with a different body is not detected; the original event is returned.
- There is no per-endpoint concurrency cap. A customer whose endpoint hangs still holds a virtual thread for up to 5 s
  per attempt.
