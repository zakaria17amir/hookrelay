# Webhook Delivery Platform: Design

Date: 2026-12-20

## Intent

A fintech company (think Wise or Revolut Business) must tell its business
customers' servers when something happens: "transfer completed", "transfer
failed", "card payment declined". The company's own application should be able
to hand an event over once and forget about it. This system takes over from
there: it delivers the event to every subscribed customer URL, signs it,
retries failures, parks events that keep failing, and keeps a record of every
attempt.

The project is also Amir's portfolio piece for junior backend roles in Europe
(Wise, Revolut, Morgan Stanley, Ericsson's Java teams). It must show Java,
Spring Boot, PostgreSQL, Kafka, microservices, object-oriented design, tests,
Docker and CI, and it must be explainable in an interview.

## Goals

- An event accepted by the system is never lost, even if a service or the
  queue is down at that moment.
- A customer endpoint that is down gets the event later, without anyone
  resending by hand.
- Each event is delivered at least once; receivers can detect duplicates.
- Receivers can verify that a request came from this system.
- Every delivery attempt is recorded and never edited.
- `docker compose up` plus one script shows all of the above on a laptop.

## Non-goals (first version)

- Web interface, user accounts, multiple sender companies, billing.
- Guaranteed ordering of events per customer.
- API gateway, Kubernetes manifests, Swagger UI.
- Automatically disabling endpoints that fail for days.
- Per-endpoint rate limits or concurrency caps.
- Secret rotation or encryption of secrets at rest.

## Anti-goals

- Services that exist only to raise the service count. Each service owns its
  own data and has a reason to be deployed separately.
- Two services sharing one database.
- Tests that only pass against mocks of Kafka or PostgreSQL.

## Constraints

- Java 21 language level (compiled with the installed JDK 23 using
  `<maven.compiler.release>21</maven.compiler.release>`).
- Maven 3.9 multi-module build. Spring Boot 4.2.0.
- PostgreSQL 17, Apache Kafka in KRaft mode (no ZooKeeper).
- Spring Data JPA and Flyway for the database. Testcontainers for integration
  tests. No Lombok.
- No dependency that saves fewer than about twenty lines of code.
- Windows development machine with Git Bash and Docker Desktop.

## Approaches

1. **Database-driven delivery with Kafka as the handoff (chosen).** Kafka
   carries each event once from intake to delivery. Delivery stores one row per
   (event, subscription) in PostgreSQL with a "next attempt at" time, and a
   poller sends whatever is due. Retries, the dead-letter list, the audit log
   and "resend" are all plain SQL. Trade-off: the poller adds up to one second
   of latency and one more moving part than a pure Kafka design.
2. **Kafka retry topics.** Failed deliveries are republished to delay topics.
   Trade-off: delays of hours fit Kafka badly, "show me everything that failed
   for customer X" needs a database anyway, and resending a single event is
   awkward. Rejected.
3. **One Spring Boot application with modules.** The simplest thing that would
   work and what many teams would really start with. Rejected because showing
   microservices is a stated requirement of the project.

Chosen by Claude as the build approach; Amir handed over the how.

## Services

| Service | Port | Database | Owns |
|---|---|---|---|
| `event-service` | 8081 | `events` | Accepting events and publishing them to Kafka |
| `subscription-service` | 8082 | `subscriptions` | Which customer URL wants which event types |
| `delivery-service` | 8083 | `deliveries` | Sending, retrying, the attempt log, resend |
| `demo-receiver` | 8090 | none | A fake customer server for the demo |

One PostgreSQL container hosts the three databases. Kafka topic:
`webhook.events`, message key = event id.

Why separate: intake must answer in milliseconds while delivery is slow and
failure-prone, so they scale and fail independently. Subscriptions change
rarely and are read by delivery only.

```
sender app --POST /events--> event-service --(events table = outbox)--> Kafka
                                                                         |
subscription-service <--GET /internal/subscriptions-- delivery-service <-+
                                                          |
                                     deliveries + delivery_attempts tables
                                                          |
                                             signed POST to customer URL
```

## Authentication

Every endpoint of the three services except `/actuator/health` requires the
header `X-Api-Key` equal to the environment variable `WEBHOOK_API_KEY`,
compared in constant time. Missing or wrong key: `401`. Each service has its
own small servlet filter; there is no shared library module.

## event-service

`POST /events`, header `Idempotency-Key` (required, 1 to 255 characters):

```json
{ "type": "transfer.completed", "customerId": "cust_42", "payload": { "transferId": "t_1", "amount": "100.00", "currency": "EUR" } }
```

- `type` and `customerId`: required, non-blank, at most 100 characters.
  `payload`: required JSON object, at most 64 KB serialized.
- New key: stores the event, answers `202` with `{ "id": "<uuid>" }`.
- Key seen before: stores nothing, answers `200` with the original id. The
  body is not compared with the original.
- Invalid input: `400`.

`GET /events/{id}` returns `{ "id", "type", "customerId", "payload",
"createdAt", "published" }` or `404`.

Table `events`: `id uuid pk`, `idempotency_key unique`, `type`, `customer_id`,
`payload jsonb`, `created_at`, `published_at null`.

**Outbox.** The `events` table is the outbox. A scheduled relay (every 1 s,
property `webhook.relay.interval`) reads up to 100 rows where `published_at is
null`, oldest first, using `FOR UPDATE SKIP LOCKED`; sends each to Kafka and
waits for the broker's acknowledgement; then sets `published_at`. A crash
between send and update publishes the event twice, which delivery tolerates.

event-service declares the topic `webhook.events` itself (3 partitions, 1
replica) so it exists before the first publish.

Kafka message value (JSON):
`{ "id", "type", "customerId", "payload", "createdAt" }`.

## subscription-service

- `POST /subscriptions` with `{ "customerId", "url", "eventTypes": ["transfer.completed"] }`
  answers `201` with `{ "id", "customerId", "url", "eventTypes", "active", "secret" }`.
  The secret is generated by the service: `whsec_` followed by 32 random bytes
  in hex. This is the only public response that contains it.
  `eventTypes` must hold 1 to 20 non-blank names. Matching is exact string
  equality; there is no wildcard and no "all events". Duplicate subscriptions
  (same customer, URL and types) are allowed and each gets its own delivery.
- `GET /subscriptions?customerId=` lists a customer's subscriptions, no secret.
- `DELETE /subscriptions/{id}` sets `active = false`, answers `204`.
- `GET /internal/subscriptions?customerId=&eventType=` returns active matches
  as `[{ "id", "url", "secret" }]`. Both parameters are required. Used by
  delivery-service.

**URL rules** (checked on create): absolute `http` or `https` URL, at most
2000 characters. Unless `webhook.allow-private-urls=true`, the scheme must be
`https` and the host must not resolve to a loopback, site-local, link-local or
wildcard address. The demo sets the property to `true`. Known limit: the check
runs at creation only, so a host that later resolves elsewhere is not caught.

Tables: `subscriptions(id uuid pk, customer_id, url, secret, active, created_at)`,
`subscription_event_types(subscription_id, event_type)`.

## delivery-service

**Consuming.** Listener on `webhook.events`, group `delivery-service`. For each
message: fetch matching subscriptions from subscription-service, then insert
one `deliveries` row per subscription. A unique constraint on
`(event_id, subscription_id)` with "on conflict do nothing" makes duplicates
harmless. If subscription-service is unreachable or the insert fails, the
listener must not skip the message: retry every 2 s without limit, so the
partition waits until the dependency is back.

A message that cannot be parsed as the JSON shape above can never succeed,
so it is logged at error level and skipped; the event itself is still in
event-service's `events` table.

Each delivery row copies what sending needs (URL, secret, event type, payload,
event created-at), so sending never depends on another service.

Table `deliveries`: `id uuid pk`, `event_id`, `subscription_id`, `customer_id`,
`event_type`, `url`, `secret`, `payload jsonb`, `event_created_at`,
`status (PENDING | DELIVERED | DEAD)`, `attempt_count`, `next_attempt_at`,
`created_at`, `delivered_at null`, `unique(event_id, subscription_id)`.

Table `delivery_attempts`: `id uuid pk`, `delivery_id`, `attempt_number`,
`attempted_at`, `response_status null`, `error null`, `duration_ms`. Rows are
only ever inserted.

**Sending.** A poller runs every 1 s (`webhook.poller.interval`). In one short
transaction it claims up to 50 `PENDING` rows whose `next_attempt_at` is due
(`FOR UPDATE SKIP LOCKED`) by moving `next_attempt_at` 60 s ahead as a lease.
It then sends each claimed delivery on its own virtual thread, without waiting
for the batch, and records the result in a second transaction.

The request:

```
POST <url>
Content-Type: application/json
X-Webhook-Id: <event id>
X-Webhook-Timestamp: <unix seconds>
X-Webhook-Signature: v1=<hex of HMAC-SHA256(secret, timestamp + "." + body)>

{"id":"<event id>","type":"...","createdAt":"...","data":{...payload...}}
```

Connect timeout 2 s, whole request 5 s, redirects not followed. Any `2xx` is
success. Everything else (other status, timeout, connection error) is a
failure.

Signature test vector: secret `whsec_test`, timestamp `1766217600`, body
`{"id":"evt_1"}` gives (computed with `openssl dgst -sha256 -hmac`)
`6add9406a60776b9a452b1dfd4c60cfc5b1e747e23fa737a7669cece0ab53562`.

**Retry rule.** At most 6 attempts. After failed attempt *n* (1 to 5) the next
attempt is due after the *n*-th delay of `webhook.retry.delays`, default
`10s,1m,5m,30m,2h`. After the 6th failure the status becomes `DEAD`. The
maximum number of attempts is always the number of delays plus one.

**Reading and resending.**

- `GET /deliveries?eventId=&customerId=&status=&page=&size=`: all filters
  optional, newest first, default size 20, maximum 100.
- `GET /deliveries/{id}`: the delivery with its attempts, oldest first. The
  secret is never returned.
- `POST /deliveries/{id}/resend`: allowed for `DEAD` and `DELIVERED`; sets
  status `PENDING`, `attempt_count = 0`, `next_attempt_at = now`; earlier
  attempts stay in the log. For `PENDING` it answers `409`.

**Object-oriented design.** The rules live in domain classes, not in services
or controllers: `RetryPolicy` (delays in, next time or "give up" out),
`Delivery` (its own state changes: `recordSuccess`, `recordFailure`,
`resend`), `WebhookSigner`. Controllers, services and repositories stay thin.

## demo-receiver

demo-receiver has no API key check; it stands in for a customer's server.

- `POST /hook/ok`: verifies the signature, logs the event id, answers `200`
  (`401` if the signature is wrong).
- `POST /hook/flaky`: answers `500` while its failure switch is on, otherwise
  behaves like `/hook/ok`. The switch starts on.
- `PUT /admin/secrets/{ok|flaky}` with the secret as the plain-text body.
- `POST /admin/flaky?fail=true|false`.

## Running and demo

`docker-compose.yml` starts PostgreSQL, Kafka, the three services and
demo-receiver. In the demo the retry delays are `2s,4s,8s,16s,32s`.

`demo.sh` (Bash, uses `curl`): creates one subscription for each receiver path
and registers their secrets with the receiver; posts one `transfer.completed`
event; shows the delivery list (one delivered, one retrying); turns the failure
switch off; waits; shows both delivered with the attempt history; posts the
same event again with the same `Idempotency-Key` and shows that no new
delivery appears.

## Tests

- Unit tests for `RetryPolicy`, `Delivery`, `WebhookSigner` (with the vector
  above) and the URL rules.
- Integration tests per service against real PostgreSQL and Kafka in
  Testcontainers; customer endpoints are a JDK `HttpServer` inside the test.
- GitHub Actions runs `mvn verify` on every push and pull request.

## Known limits

- Secrets are stored as plain text in two databases.
- One API key for everything, including the internal subscription lookup.
- A customer whose endpoint hangs still uses one virtual thread for up to 5 s
  per attempt; there is no per-endpoint cap.
- A delivery whose send finishes after its 60 s lease would be sent twice; the
  5 s timeout makes that unlikely, and receivers deduplicate on `X-Webhook-Id`.

## Left to the builder

Package layout inside each service, class names not named here, DTO shapes for
error responses, exact Flyway file names, logging, and the README wording.
