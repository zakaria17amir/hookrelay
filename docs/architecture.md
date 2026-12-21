# Architecture

This page shows what is built today and what is still planned. The source of truth for the target design is the
[design spec](superpowers/specs/2026-12-20-webhook-delivery-design.md); the build order is in the
[implementation plan](superpowers/plans/2026-12-20-webhook-delivery.md).

| Status | Parts |
|---|---|
| Implemented (Tasks 1 to 3) | `subscription-service` (CRUD, URL rules, internal lookup, API key filter), `event-service` intake with idempotency (API key filter, `events` table) |
| Planned (Tasks 4 to 9) | Outbox relay and Kafka (4), `delivery-service` (5 to 8), `demo-receiver`, Docker Compose, demo script (9) |

## 1. System architecture

Solid boxes are implemented. Dashed boxes are planned and do not exist in the repository yet.

```mermaid
flowchart LR
    sender["Sender app<br/>(fintech backend)"]

    subgraph implemented["Implemented"]
        direction TB
        evt["event-service :8081"]
        evtdb[("events DB<br/>table events")]
        sub["subscription-service :8082"]
        subdb[("subscriptions DB<br/>tables subscriptions,<br/>subscription_event_types")]
        evt --> evtdb
        sub --> subdb
    end

    subgraph planned["Planned"]
        direction TB
        kafka{{"Kafka<br/>topic webhook.events"}}
        del["delivery-service :8083"]
        deldb[("deliveries DB<br/>deliveries,<br/>delivery_attempts")]
        recv["Customer webhook receivers<br/>(demo-receiver :8090 in the demo)"]
        kafka --> del
        del --> deldb
        del -- "signed POST" --> recv
    end

    sender -- "POST /events<br/>Idempotency-Key" --> evt
    sender -- "manage subscriptions" --> sub
    evt -. "outbox relay (Task 4)" .-> kafka
    del -. "GET /internal/subscriptions" .-> sub

    classDef todo stroke-dasharray: 5 5,fill:#f6f6f6,color:#555;
    class kafka,del,deldb,recv todo;
```

Each service owns its database. The services share no code, so `ApiKeyFilter` exists once per service.

## 2. Use cases

GitHub's Mermaid has no UML use case diagram, so this is a flowchart with the system boundary as a subgraph. Dashed
use cases are planned.

```mermaid
flowchart LR
    sender(["Sender Application"])
    operator(["Merchant / Operator"])
    receiver(["Customer Receiver"])

    subgraph system["Webhook Delivery Platform"]
        uc1(["Manage Subscriptions"])
        uc2(["Validate Webhook URL"])
        uc3(["Ingest Event with Idempotency"])
        uc4(["Inspect Event"])
        uc5(["Relay Outbox to Kafka<br/>Planned"])
        uc6(["Deliver and Retry Signed Webhooks<br/>Planned"])
        uc7(["Inspect and Resend Deliveries<br/>Planned"])
    end

    operator --- uc1
    uc1 -. "includes" .-> uc2
    sender --- uc3
    sender --- uc4
    uc3 -. "feeds" .-> uc5
    uc5 -. "feeds" .-> uc6
    uc6 --- receiver
    operator --- uc7

    classDef todo stroke-dasharray: 5 5,fill:#f6f6f6,color:#555;
    class uc5,uc6,uc7 todo;
```

Who may do what is not enforced per actor: every endpoint except `/actuator/health` takes the same `X-Api-Key`.

## 3. Class diagram

Both modules keep all classes package-private except the `*Application` entry points. `JpaRepository` and
`OncePerRequestFilter` are Spring types. Records nested in the controllers are shown as separate classes.

```mermaid
classDiagram
    direction LR

    namespace dev_hookrelay_subscription {
        class SubscriptionController {
            +create(CreateRequest) SubscriptionResponse
            +list(String customerId) List~SubscriptionResponse~
            +lookup(String customerId, String eventType) List~InternalSubscription~
            +delete(UUID id) void
        }
        class CreateRequest {
            <<record>>
            customerId
            url
            eventTypes
        }
        class SubscriptionResponse {
            <<record>>
            id
            customerId
            url
            eventTypes
            active
            secret
        }
        class InternalSubscription {
            <<record>>
            id
            url
            secret
        }
        class SubscriptionService {
            +create(String customerId, String url, Set eventTypes) Subscription
            +listByCustomer(String customerId) List~Subscription~
            +findActiveTargets(String customerId, String eventType) List~Subscription~
            +deactivate(UUID id) void
        }
        class UrlPolicy {
            -boolean allowPrivate
            +validate(String url) void
        }
        class InvalidUrlException {
            <<HTTP 400>>
        }
        class SubscriptionRepository {
            <<interface>>
            +findByCustomerId(String) List~Subscription~
            +findActiveByCustomerIdAndEventType(String, String) List~Subscription~
        }
        class Subscription {
            -UUID id
            -String customerId
            -String url
            -String secret
            -boolean active
            -Instant createdAt
            -Set~String~ eventTypes
            +deactivate() void
        }
        class SubscriptionApiKeyFilter["ApiKeyFilter (subscription)"] {
            +shouldNotFilter(request) boolean
            +doFilterInternal(request, response, chain) void
        }
    }

    namespace dev_hookrelay_event {
        class EventController {
            +create(String idempotencyKey, CreateRequest) ResponseEntity~CreatedResponse~
            +get(UUID id) EventResponse
        }
        class EventService {
            +accept(String idempotencyKey, String type, String customerId, JsonNode payload) AcceptResult
            +get(UUID id) Event
        }
        class AcceptResult {
            <<record>>
            id
            created
        }
        class EventRepository {
            <<interface>>
            +findByIdempotencyKey(String) Optional~Event~
        }
        class Event {
            -UUID id
            -String idempotencyKey
            -String type
            -String customerId
            -JsonNode payload
            -Instant createdAt
            -Instant publishedAt
            +markPublished(Instant now) void
            +isPublished() boolean
        }
        class EventApiKeyFilter["ApiKeyFilter (event)"] {
            +shouldNotFilter(request) boolean
            +doFilterInternal(request, response, chain) void
        }
    }

    SubscriptionController --> SubscriptionService
    SubscriptionController ..> CreateRequest
    SubscriptionController ..> SubscriptionResponse
    SubscriptionController ..> InternalSubscription
    SubscriptionService --> SubscriptionRepository
    SubscriptionService --> UrlPolicy
    UrlPolicy ..> InvalidUrlException : throws
    SubscriptionRepository ..> Subscription

    EventController --> EventService
    EventService --> EventRepository
    EventService ..> AcceptResult
    EventRepository ..> Event
```

`ApiKeyFilter` has the same shape in both modules: it extends `OncePerRequestFilter` and is registered as a Spring
component, so it has no explicit relation to the controllers.

## 4. Entity-relationship diagram

Only the tables created by the two `V1__init.sql` migrations exist. The `deliveries` and `delivery_attempts` tables of
the planned `delivery-service` are described in the
[design spec](superpowers/specs/2026-12-20-webhook-delivery-design.md#delivery-service).

The two databases are separate. `events` has no foreign key to `subscriptions`; events and subscriptions only meet in
`delivery-service` through the customer id and event type.

```mermaid
erDiagram
    subscriptions ||--|{ subscription_event_types : "has (ON DELETE CASCADE)"

    subscriptions {
        UUID id PK
        VARCHAR(100) customer_id "NOT NULL, indexed"
        VARCHAR(2000) url "NOT NULL"
        VARCHAR(128) secret "NOT NULL"
        BOOLEAN active "NOT NULL, default TRUE"
        TIMESTAMPTZ created_at "NOT NULL"
    }

    subscription_event_types {
        UUID subscription_id PK, FK
        VARCHAR(100) event_type PK "composite PK with subscription_id"
    }

    events {
        UUID id PK
        VARCHAR(255) idempotency_key UK "NOT NULL"
        VARCHAR(100) type "NOT NULL"
        VARCHAR(100) customer_id "NOT NULL"
        JSONB payload "NOT NULL"
        TIMESTAMPTZ created_at "NOT NULL"
        TIMESTAMPTZ published_at "NULL until published"
    }
```

`events` also has a partial index `idx_events_unpublished (created_at) WHERE published_at IS NULL`, for the planned
outbox relay.

## 5. Sequence diagrams

### 5.1 Idempotent event intake (implemented)

`EventService.accept` is deliberately not transactional. The insert runs in its own transaction through
`saveAndFlush`, so when it fails on the unique constraint, only that transaction is rolled back and the follow-up
lookup runs in a fresh one.

```mermaid
sequenceDiagram
    autonumber
    participant S as Sender app
    participant F as ApiKeyFilter
    participant C as EventController
    participant V as EventService
    participant DB as events DB

    S->>F: POST /events (X-Api-Key, Idempotency-Key)
    alt missing or wrong key
        F-->>S: 401
    end
    F->>C: request
    C->>C: validate header, type, customerId, payload is object and at most 64 KB
    alt invalid
        C-->>S: 400
    end
    C->>V: accept(key, type, customerId, payload)
    V->>DB: SELECT by idempotency_key
    alt key already stored
        DB-->>V: existing row
        V-->>C: AcceptResult(id, created=false)
        C-->>S: 200 {id}
    else key not found
        V->>DB: INSERT (saveAndFlush, own transaction)
        alt insert succeeds
            V-->>C: AcceptResult(id, created=true)
            C-->>S: 202 {id}
        else unique constraint violated (concurrent duplicate)
            DB-->>V: DataIntegrityViolationException
            V->>DB: SELECT by idempotency_key (fresh lookup)
            DB-->>V: row written by the winning request
            V-->>C: AcceptResult(id, created=false)
            C-->>S: 200 {id}
        end
    end
```

### 5.2 Subscription creation and internal lookup (implemented)

```mermaid
sequenceDiagram
    autonumber
    participant A as Operator or sender app
    participant C as SubscriptionController
    participant V as SubscriptionService
    participant P as UrlPolicy
    participant DB as subscriptions DB

    A->>C: POST /subscriptions (customerId, url, eventTypes)
    C->>C: validate sizes and non-blank fields
    C->>V: create(customerId, url, eventTypes)
    V->>P: validate(url)
    alt url violates policy
        P-->>V: InvalidUrlException
        C-->>A: 400
    end
    V->>V: secret = whsec_ + 32 random bytes as hex
    V->>DB: INSERT subscription and event types
    V-->>C: Subscription
    C-->>A: 201 {id, customerId, url, eventTypes, active, secret}

    Note over A,DB: Lookup used later by delivery-service (planned caller)
    A->>C: GET /internal/subscriptions?customerId=&eventType=
    C->>V: findActiveTargets(customerId, eventType)
    V->>DB: active subscriptions with exactly this event type
    DB-->>V: rows
    C-->>A: 200 [{id, url, secret}]
```

### 5.3 End-to-end outbox and delivery (planned)

This is the target architecture from the spec. Nothing after the first two steps exists yet.

```mermaid
sequenceDiagram
    autonumber
    participant S as Sender app
    participant E as event-service
    participant K as Kafka webhook.events
    participant D as delivery-service
    participant U as subscription-service
    participant R as Customer receiver

    S->>E: POST /events (implemented)
    E->>E: store row with published_at NULL (implemented)
    loop every 1 s (Task 4)
        E->>E: read up to 100 unpublished rows, FOR UPDATE SKIP LOCKED
        E->>K: send, wait for broker ack
        E->>E: set published_at
    end
    K->>D: EventMessage (Task 6)
    D->>U: GET /internal/subscriptions?customerId=&eventType=
    U-->>D: targets (id, url, secret)
    D->>D: insert one delivery per target, ON CONFLICT DO NOTHING
    loop every 1 s (Task 7)
        D->>D: claim due PENDING rows, 60 s lease
        D->>R: POST signed body (X-Webhook-Signature v1=HMAC-SHA256)
        alt 2xx
            D->>D: status DELIVERED, log attempt
        else failure and attempts left
            D->>D: next_attempt_at from retry delays, log attempt
        else sixth failure
            D->>D: status DEAD, log attempt
        end
    end
```
