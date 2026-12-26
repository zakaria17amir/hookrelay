# Architecture

All nine tasks of the [implementation plan](superpowers/plans/2026-12-20-webhook-delivery.md) are built. The target
design and its reasoning are in the [design spec](superpowers/specs/2026-12-20-webhook-delivery-design.md). This page
shows the system as it exists in the repository.

| Module | Port | Database | Role |
|---|---|---|---|
| `event-service` | 8081 | `events` | Accepts events once per idempotency key and publishes them to Kafka through an outbox |
| `subscription-service` | 8082 | `subscriptions` | Stores which customer URL wants which event types |
| `delivery-service` | 8083 | `deliveries` | Consumes events, fans out to deliveries, sends signed webhooks, retries, logs every attempt, resends |
| `demo-receiver` | 8090 | none | Fake customer server for the demo |

## 1. System architecture

```mermaid
flowchart LR
    sender["Sender app<br/>(fintech backend)"]
    admin["Customer admin / operator"]
    customer["Customer server<br/>(demo-receiver :8090)"]

    subgraph evtsvc["event-service :8081"]
        evtapi["EventController<br/>EventService"]
        relay["OutboxRelay<br/>every 1 s"]
    end
    evtdb[("events DB<br/>events")]

    kafka{{"Kafka<br/>topic webhook.events<br/>3 partitions"}}

    subgraph subsvc["subscription-service :8082"]
        subapi["SubscriptionController<br/>SubscriptionService<br/>UrlPolicy"]
    end
    subdb[("subscriptions DB<br/>subscriptions<br/>subscription_event_types")]

    subgraph delsvc["delivery-service :8083"]
        consumer["EventConsumer<br/>DeliveryFanout<br/>SubscriptionClient"]
        poller["DeliveryPoller<br/>every 1 s"]
        claimer["DeliveryClaimer"]
        sender2["WebhookSender"]
        recorder["DeliveryRecorder"]
        delapi["DeliveryController"]
    end
    deldb[("deliveries DB<br/>deliveries<br/>delivery_attempts")]

    sender -- "POST /events" --> evtapi
    evtapi --> evtdb
    relay -- "read unpublished<br/>mark published" --> evtdb
    relay -- "publish JSON" --> kafka

    admin -- "POST / GET / DELETE<br/>/subscriptions" --> subapi
    subapi --> subdb

    kafka --> consumer
    consumer -- "GET /internal/subscriptions" --> subapi
    consumer -- "insert, skip duplicates" --> deldb

    poller --> claimer
    claimer -- "claim due rows" --> deldb
    poller --> sender2
    poller --> recorder
    recorder -- "state + attempt log" --> deldb
    sender2 -- "signed POST" --> customer

    admin -- "GET /deliveries<br/>POST /deliveries/id/resend" --> delapi
    delapi --> deldb
```

Each service owns its database and the services share no code, so each has its own `ApiKeyFilter`. Every endpoint
except `/actuator/health` needs the header `X-Api-Key`; `demo-receiver` has no key check because it stands in for a
customer's server.

## 2. Use cases

GitHub's Mermaid has no UML use case diagram, so this is a flowchart with the system boundary as a subgraph.

```mermaid
flowchart LR
    sender(["Sender Application"])
    admin(["Customer Admin"])
    operator(["Operator"])
    customer(["Customer Server"])

    subgraph system["HookRelay"]
        uc1(["Manage Subscriptions"])
        uc2(["Validate Webhook URL"])
        uc3(["Ingest Event with Idempotency"])
        uc4(["Inspect Event"])
        uc5(["Relay Outbox to Kafka"])
        uc6(["Fan Out Event to Deliveries"])
        uc7(["Deliver and Retry Signed Webhooks"])
        uc8(["List and Inspect Deliveries"])
        uc9(["Resend Finished Delivery"])
    end

    admin --- uc1
    uc1 -. "includes" .-> uc2
    sender --- uc3
    sender --- uc4
    uc3 -. "feeds" .-> uc5
    uc5 -. "feeds" .-> uc6
    uc6 -. "feeds" .-> uc7
    uc7 --- customer
    operator --- uc8
    operator --- uc9
```

Who may do what is not enforced per actor: all endpoints share one API key.

## 3. Class diagrams

Classes are package-private except where another package needs them (for example `Event`, `EventRepository` and the
`delivery-service` classes). `ApiKeyFilter` has the same shape in the three services: it extends
`OncePerRequestFilter` with `shouldNotFilter` and `doFilterInternal`, and is picked up as a Spring component, so it is
left out of the diagrams. Records nested in controllers are drawn as separate classes.

### 3.1 Intake and subscriptions

```mermaid
classDiagram
    direction LR

    namespace subscription_service {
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
    }

    namespace event_service {
        class EventController {
            +create(String idempotencyKey, CreateEventRequest) ResponseEntity~CreatedResponse~
            +get(UUID id) EventResponse
        }
        class CreateEventRequest {
            <<record>>
            type
            customerId
            payload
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
            +findPendingBatch() List~Event~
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
            +getPublishedAt() Instant
        }
        class OutboxRelay {
            +publishPending() int
        }
        class EventMessage {
            <<record>>
            id
            type
            customerId
            payload
            createdAt
            +from(Event event)$ EventMessage
        }
        class KafkaTopicConfig {
            +String TOPIC$
            ~webhookEventsTopic() NewTopic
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
    EventController ..> CreateEventRequest
    EventService --> EventRepository
    EventService ..> AcceptResult
    EventRepository ..> Event
    OutboxRelay --> EventRepository
    OutboxRelay ..> EventMessage
    OutboxRelay ..> KafkaTopicConfig : topic name
    EventMessage ..> Event
```

The two `CreateRequest` records in the controllers are named differently here only to keep the diagram unambiguous; in
the code both are called `CreateRequest`, nested in their controller.

### 3.2 Delivery and demo receiver

```mermaid
classDiagram
    direction LR

    namespace delivery_domain {
        class Delivery {
            -UUID id
            -UUID eventId
            -UUID subscriptionId
            -String customerId
            -String eventType
            -String url
            -String secret
            -String payload
            -Instant eventCreatedAt
            -Instant createdAt
            -DeliveryStatus status
            -int attemptCount
            -Instant nextAttemptAt
            -Instant deliveredAt
            +pending(...)$ Delivery
            +leaseUntil(Instant until) void
            +recordSuccess(Instant now) void
            +recordFailure(RetryPolicy policy, Instant now) void
            +resend(Instant now) void
        }
        class DeliveryStatus {
            <<enumeration>>
            PENDING
            DELIVERED
            DEAD
        }
        class RetryPolicy {
            -List~Duration~ delays
            +maxAttempts() int
            +nextAttemptAt(int failedAttempts, Instant now) Optional~Instant~
            +delays() List~Duration~
        }
        class WebhookSigner {
            +sign(String secret, long timestampSeconds, byte[] body)$ String
        }
        class DeliveryRepository {
            <<interface>>
            +insertIfAbsent(Delivery) int
            +findDueBatch(Instant now, int limit) List~Delivery~
            +findByEventId(UUID eventId) List~Delivery~
        }
    }

    namespace delivery_consuming {
        class EventConsumer {
            +onEvent(EventMessage event) void
        }
        class DeliveryFanout {
            +createDeliveries(EventMessage event) int
        }
        class SubscriptionClient {
            +findMatching(String customerId, String eventType) List~SubscriptionTarget~
        }
        class SubscriptionTarget {
            <<record>>
            id
            url
            secret
        }
        class ConsumedEventMessage["EventMessage (consuming)"] {
            <<record>>
            id
            type
            customerId
            payload
            createdAt
        }
        class KafkaConsumerConfig {
            ~eventMessageDeserializer(JsonMapper) DefaultKafkaConsumerFactoryCustomizer
            ~kafkaErrorHandler() DefaultErrorHandler
        }
    }

    namespace delivery_sending {
        class DeliveryPoller {
            +pollOnce() int
        }
        class DeliveryClaimer {
            +claimDue(Instant now, int limit) List~Delivery~
        }
        class WebhookSender {
            +send(Delivery delivery, Instant now) AttemptResult
        }
        class AttemptResult {
            <<record>>
            responseStatus
            error
            durationMs
            +success() boolean
        }
        class DeliveryRecorder {
            +record(UUID deliveryId, AttemptResult result, Instant now) void
        }
        class DeliveryAttempt {
            -UUID id
            -UUID deliveryId
            -int attemptNumber
            -Instant attemptedAt
            -Integer responseStatus
            -String error
            -long durationMs
        }
        class DeliveryAttemptRepository {
            <<interface>>
            +findByDeliveryIdOrderByAttemptedAtAscAttemptNumberAsc(UUID) List~DeliveryAttempt~
        }
    }

    namespace delivery_api {
        class DeliveryController {
            +list(UUID eventId, String customerId, DeliveryStatus status, int page, int size) List~DeliveryView~
            +get(UUID id) DeliveryView
            +resend(UUID id) DeliveryView
        }
        class DeliveryView {
            <<record>>
            +summary(Delivery)$ DeliveryView
            +detail(Delivery, List~DeliveryAttempt~)$ DeliveryView
        }
        class AttemptView {
            <<record>>
            +of(DeliveryAttempt)$ AttemptView
        }
    }

    namespace demo_receiver {
        class HookController {
            +ok(byte[] body, String eventId, String timestamp, String signature) ResponseEntity~Void~
            +flaky(byte[] body, String eventId, String timestamp, String signature) ResponseEntity~Void~
        }
        class AdminController {
            +setSecret(String target, String secret) void
            +setFlaky(boolean fail) void
        }
        class ReceiverState {
            +setSecret(String target, String secret) void
            +secret(String target) Optional~String~
            +isFailing() boolean
            +setFailing(boolean fail) void
            +reset() void
        }
    }

    EventConsumer --> DeliveryFanout
    EventConsumer ..> ConsumedEventMessage
    DeliveryFanout --> SubscriptionClient
    DeliveryFanout --> DeliveryRepository
    SubscriptionClient ..> SubscriptionTarget
    KafkaConsumerConfig ..> ConsumedEventMessage : deserializes
    DeliveryFanout ..> Delivery : creates

    DeliveryPoller --> DeliveryClaimer
    DeliveryPoller --> WebhookSender
    DeliveryPoller --> DeliveryRecorder
    DeliveryClaimer --> DeliveryRepository
    WebhookSender ..> WebhookSigner
    WebhookSender ..> AttemptResult
    DeliveryRecorder --> DeliveryRepository
    DeliveryRecorder --> DeliveryAttemptRepository
    DeliveryRecorder --> RetryPolicy
    DeliveryRecorder ..> DeliveryAttempt
    Delivery --> DeliveryStatus
    Delivery ..> RetryPolicy

    DeliveryController --> DeliveryRepository
    DeliveryController --> DeliveryAttemptRepository
    DeliveryController ..> DeliveryView
    DeliveryView ..> AttemptView

    HookController --> ReceiverState
    AdminController --> ReceiverState
```

`ConsumedEventMessage` is the `delivery-service` copy of `EventMessage`; the two modules share no code, so the record is
declared in both. Its constructor rejects missing fields, a blank `type` or `customerId`, and a payload that is not a
JSON object, which makes such a message a permanent failure that is skipped.

## 4. Entity-relationship diagram

Three databases, five tables, taken from the three `V1__init.sql` files. The relationships between databases are
logical only: there is no foreign key across databases.

```mermaid
erDiagram
    subscriptions ||--|{ subscription_event_types : "has (ON DELETE CASCADE)"
    events ||..o{ deliveries : "logical, event_id"
    subscriptions ||..o{ deliveries : "logical, subscription_id"
    deliveries ||--o{ delivery_attempts : "logged by"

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

    deliveries {
        UUID id PK
        UUID event_id UK "NOT NULL, unique with subscription_id"
        UUID subscription_id UK "NOT NULL"
        VARCHAR(100) customer_id "NOT NULL"
        VARCHAR(100) event_type "NOT NULL"
        VARCHAR(2000) url "NOT NULL"
        VARCHAR(255) secret "NOT NULL"
        JSONB payload "NOT NULL"
        TIMESTAMPTZ event_created_at "NOT NULL"
        VARCHAR(20) status "NOT NULL, PENDING or DELIVERED or DEAD"
        INT attempt_count "NOT NULL"
        TIMESTAMPTZ next_attempt_at "NOT NULL"
        TIMESTAMPTZ created_at "NOT NULL"
        TIMESTAMPTZ delivered_at "NULL until delivered"
    }

    delivery_attempts {
        UUID id PK
        UUID delivery_id FK "NOT NULL"
        INT attempt_number "NOT NULL"
        TIMESTAMPTZ attempted_at "NOT NULL"
        INT response_status "NULL if no response"
        VARCHAR(500) error "NULL if a response arrived"
        BIGINT duration_ms "NOT NULL"
    }
```

Extra indexes: `idx_subscriptions_customer_id`; on `events` the partial `idx_events_unpublished (created_at) WHERE
published_at IS NULL` for the relay; on `deliveries` the partial `idx_deliveries_due (next_attempt_at) WHERE status =
'PENDING'` for the poller, `idx_deliveries_customer_created (customer_id, created_at DESC)` and
`idx_deliveries_event (event_id)` for the read API; `idx_delivery_attempts_delivery (delivery_id, attempt_number)`.

## 5. Delivery lifecycle

`maxAttempts` is the number of configured retry delays plus one (6 with the default `10s,1m,5m,30m,2h`).

```mermaid
stateDiagram-v2
    [*] --> PENDING : created by DeliveryFanout
    PENDING --> DELIVERED : 2xx response
    PENDING --> PENDING : failed attempt and attempts left, next attempt after the n-th delay
    PENDING --> DEAD : failed attempt number maxAttempts
    DELIVERED --> PENDING : resend
    DEAD --> PENDING : resend
    note right of PENDING
        resend of a PENDING delivery answers 409
        redirects, timeouts and connection errors are failures
    end note
```

A resend sets `attemptCount` to 0 and makes the delivery due immediately. Earlier attempts stay in `delivery_attempts`.

## 6. Sequence diagrams

### 6.1 Idempotent event intake

`EventService.accept` is deliberately not transactional. The insert runs in its own transaction through
`saveAndFlush`, so when it fails on the unique constraint only that transaction is rolled back and the follow-up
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

### 6.2 Subscription creation and internal lookup

```mermaid
sequenceDiagram
    autonumber
    participant A as Customer admin
    participant C as SubscriptionController
    participant V as SubscriptionService
    participant P as UrlPolicy
    participant DB as subscriptions DB
    participant D as SubscriptionClient (delivery-service)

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

    Note over D,DB: Lookup used by delivery-service for each event
    D->>C: GET /internal/subscriptions?customerId=&eventType= (X-Api-Key)
    C->>V: findActiveTargets(customerId, eventType)
    V->>DB: active subscriptions with exactly this event type
    DB-->>V: rows
    C-->>D: 200 [{id, url, secret}]
```

### 6.3 End to end: relay, fan-out, signed delivery, retry and resend

```mermaid
sequenceDiagram
    autonumber
    participant S as Sender app
    participant E as event-service
    participant R as OutboxRelay
    participant K as Kafka webhook.events
    participant EC as EventConsumer and DeliveryFanout
    participant U as subscription-service
    participant DB as deliveries DB
    participant P as DeliveryPoller
    participant W as WebhookSender
    participant C as Customer server
    participant O as Operator

    S->>E: POST /events
    E->>E: store row with published_at NULL
    E-->>S: 202 {id}

    loop every webhook.relay.interval (1 s)
        R->>E: findPendingBatch (up to 100, FOR UPDATE SKIP LOCKED)
        R->>K: send EventMessage, wait up to 5 s for ack
        R->>E: markPublished (stops the batch at the first failure)
    end

    K->>EC: EventMessage
    EC->>U: GET /internal/subscriptions (outside any DB transaction)
    U-->>EC: targets (id, url, secret)
    EC->>DB: insertIfAbsent per target (ON CONFLICT DO NOTHING)
    Note over EC,K: lookup or insert failure is retried every 2 s without limit, unparseable message is skipped

    loop every webhook.poller.interval (1 s)
        P->>DB: claimDue (50 rows, FOR UPDATE SKIP LOCKED, lease 60 s)
        P->>W: send on a virtual thread
        W->>C: POST signed JSON (X-Webhook-Id, X-Webhook-Timestamp, X-Webhook-Signature v1=hex)
        alt 2xx
            C-->>W: 200
            P->>DB: DeliveryRecorder.record: DELIVERED, attempt logged
        else non-2xx, redirect, timeout or connection error, attempts left
            P->>DB: record: stays PENDING, next_attempt_at after the n-th delay, attempt logged
        else failure on the last attempt
            P->>DB: record: DEAD, attempt logged
        end
    end

    O->>DB: GET /deliveries and GET /deliveries/id via DeliveryController
    O->>DB: POST /deliveries/id/resend (DEAD or DELIVERED becomes PENDING with attemptCount 0)
```
