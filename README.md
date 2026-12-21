# HookRelay

A fintech application produces events such as `transfer.completed`, and its customers want to hear about them on their
own HTTPS endpoints. Calling those endpoints directly from the application is fragile: a slow or failing customer server
must not block or lose anything. HookRelay accepts each event once, then delivers it signed and with retries to every
subscribed customer URL, and keeps a full log of every attempt.

Today the intake side exists: `subscription-service` and `event-service`. Kafka, the outbox relay and `delivery-service`
are planned.

## Architecture

Solid boxes are implemented, dashed boxes are planned.

```mermaid
flowchart LR
    sender["Sender app"] -- "POST /events" --> evt["event-service :8081"]
    sender -- "manage subscriptions" --> sub["subscription-service :8082"]
    evt --> evtdb[("events DB")]
    sub --> subdb[("subscriptions DB")]
    evt -. "outbox relay" .-> kafka{{"Kafka"}}
    kafka -.-> del["delivery-service :8083"]
    del -. "lookup" .-> sub
    del -.-> deldb[("deliveries DB")]
    del -. "signed POST" .-> recv["Customer receivers"]

    classDef todo stroke-dasharray: 5 5,fill:#f6f6f6,color:#555;
    class kafka,del,deldb,recv todo;
```

More diagrams (use cases, classes, ER, sequences): [docs/architecture.md](docs/architecture.md).

- Design spec: [docs/superpowers/specs/2026-12-20-webhook-delivery-design.md](docs/superpowers/specs/2026-12-20-webhook-delivery-design.md)
- Implementation plan: [docs/superpowers/plans/2026-12-20-webhook-delivery.md](docs/superpowers/plans/2026-12-20-webhook-delivery.md)

## Status

| Task | Scope | Status |
|---|---|---|
| 1 | Maven skeleton, CI, `subscription-service` CRUD with API key auth | Done |
| 2 | URL rules and the internal subscription lookup | Done |
| 3 | `event-service` intake with idempotency | Done |
| 4 | Outbox relay to Kafka | Planned |
| 5 | `delivery-service` domain rules (retry policy, signer, delivery state) | Planned |
| 6 | Consume events and fan out to deliveries | Planned |
| 7 | Poller, signed sending, attempt log | Planned |
| 8 | Delivery read API and resend | Planned |
| 9 | `demo-receiver`, containers, demo script | Planned |

## Tech stack

Java 21, Spring Boot 4.2.0 (Web MVC, Data JPA, Validation, Actuator), PostgreSQL 17, Flyway, Testcontainers 2, JUnit,
GitHub Actions. Apache Kafka (KRaft) and Docker Compose arrive with Task 4 and Task 9. There is no Lombok and no shared
library module.

## API

Every endpoint except `/actuator/health` needs the header `X-Api-Key` with the value of the environment variable
`WEBHOOK_API_KEY`. A missing or wrong key gives `401`, and so does a service started without the variable set.

Each service expects its own PostgreSQL database (`subscriptions`, `events`) at `localhost:5432` with user and password
`postgres`. Override with the standard `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and
`SPRING_DATASOURCE_PASSWORD`. Flyway creates the tables on start.

```bash
export WEBHOOK_API_KEY=dev-key
mvn -B -pl subscription-service spring-boot:run   # port 8082
mvn -B -pl event-service spring-boot:run          # port 8081
```

### subscription-service (port 8082)

Set `WEBHOOK_ALLOW_PRIVATE_URLS=true` to register `http` and `localhost` URLs. By default only `https` URLs that resolve
to public addresses are accepted.

| Method and path | Success | Errors |
|---|---|---|
| `POST /subscriptions` | `201` with `id`, `customerId`, `url`, `eventTypes`, `active`, `secret` | `400` invalid body or URL |
| `GET /subscriptions?customerId=` | `200`, list without `secret` | `400` missing or blank `customerId` |
| `DELETE /subscriptions/{id}` | `204`, sets `active` to false | `404` unknown id |
| `GET /internal/subscriptions?customerId=&eventType=` | `200`, active exact matches as `id`, `url`, `secret` | `400` missing or blank parameter |

`eventTypes` holds 1 to 20 non-blank names of at most 100 characters. `customerId` is at most 100 characters and `url` at
most 2000. The secret is `whsec_` followed by 64 hex characters and appears only in the creation response and the
internal lookup.

```bash
curl -X POST http://localhost:8082/subscriptions \
  -H "X-Api-Key: dev-key" -H "Content-Type: application/json" \
  -d '{"customerId":"cust_42","url":"https://93.184.216.34/hook","eventTypes":["transfer.completed"]}'

curl "http://localhost:8082/subscriptions?customerId=cust_42" -H "X-Api-Key: dev-key"

curl -X DELETE http://localhost:8082/subscriptions/<id> -H "X-Api-Key: dev-key"

curl "http://localhost:8082/internal/subscriptions?customerId=cust_42&eventType=transfer.completed" \
  -H "X-Api-Key: dev-key"
```

### event-service (port 8081)

| Method and path | Success | Errors |
|---|---|---|
| `POST /events` | `202` with `{"id"}` for a new key, `200` with the original `{"id"}` for a known key | `400` invalid input |
| `GET /events/{id}` | `200` with `id`, `type`, `customerId`, `payload`, `createdAt`, `published` | `404` unknown id |

`Idempotency-Key` is required, 1 to 255 characters. `type` and `customerId` are non-blank, at most 100 characters.
`payload` must be a JSON object of at most 64 KB. For a known key nothing is stored and the body is not compared with
the original. `published` stays `false` until the outbox relay (Task 4) exists.

```bash
curl -X POST http://localhost:8081/events \
  -H "X-Api-Key: dev-key" -H "Idempotency-Key: transfer-t_1" -H "Content-Type: application/json" \
  -d '{"type":"transfer.completed","customerId":"cust_42","payload":{"transferId":"t_1","amount":"100.00","currency":"EUR"}}'

curl http://localhost:8081/events/<id> -H "X-Api-Key: dev-key"
```

## Build, test and Javadoc

Prerequisites: JDK 21 or newer, Maven 3.9 or newer, and a running Docker daemon for the integration tests, which start
real PostgreSQL 17 containers through Testcontainers.

```bash
mvn -B verify                              # unit tests (Surefire) and *IT tests (Failsafe)
mvn -B javadoc:javadoc -Dshow=package      # output in <module>/target/reports/apidocs
```

## Design decisions and known limits

- Each service has its own database, and no code is shared between services. Every service carries its own small
  `ApiKeyFilter`.
- The API key is compared in constant time (`MessageDigest.isEqual`).
- The `events` table is the outbox. Idempotency comes from a unique constraint on `idempotency_key`; when two requests
  race on the same key, the loser catches the constraint violation and returns the winner's id.
- Delivery is planned as database-driven: Kafka hands events to `delivery-service`, which stores one row per
  subscription and sends whatever is due. A crash in the relay can publish an event twice; delivery is designed to
  tolerate that.
- Secrets are stored as plain text in the database.
- One API key covers everything, including the internal subscription lookup.
- The URL rules run only when a subscription is created. A host that later resolves to a private address is not caught.
- A repeated `Idempotency-Key` with a different body is not detected; the original event is returned.
