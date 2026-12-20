# Webhook Delivery Platform Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a system that accepts an event once from a fintech's application and reliably delivers it, signed and retried, to every subscribed customer URL, with a full attempt log.

**Architecture:** Three Spring Boot services, each with its own PostgreSQL database. `event-service` stores events and publishes them to Kafka through an outbox; `delivery-service` consumes them, asks `subscription-service` who wants them, stores one delivery row per subscription and sends due rows from a poller. A fourth small app, `demo-receiver`, plays the customer's server.

**Tech Stack:** Java 21, Maven multi-module, Spring Boot 4.2.0 (Web MVC, Data JPA, Kafka, Validation, Actuator), Flyway, PostgreSQL 17, Apache Kafka (KRaft), Testcontainers 2, JUnit, Docker Compose, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-20-webhook-delivery-design.md` (read it first; every value below comes from it).

## Global Constraints

- Maven `groupId` `dev.hookrelay`, version `0.1.0-SNAPSHOT`. Base packages: `dev.hookrelay.event`, `dev.hookrelay.subscription`, `dev.hookrelay.delivery`, `dev.hookrelay.receiver`.
- Parent POM inherits `spring-boot-starter-parent` 4.2.0 and sets `<maven.compiler.release>21</maven.compiler.release>`. Do not move to 4.2.1 (published 2026-12-18, under 7 days old).
- Spring Boot 4 starter names differ from 3.x (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-kafka`, and a `-test` companion per starter). Testcontainers 2 artifacts are `testcontainers-postgresql`, `testcontainers-kafka`, `testcontainers-junit-jupiter`. Jackson is version 3 (`tools.jackson.*` packages). Confirm each name against the Boot 4.2 reference docs before the first build; do not guess from 3.x memory.
- No Lombok, no shared library module, no API gateway, no Swagger. Add no dependency beyond those named in a task.
- Ports: event 8081, subscription 8082, delivery 8083, receiver 8090. Databases: `events`, `subscriptions`, `deliveries`. Topic: `webhook.events`.
- All endpoints of the three services except `/actuator/health` need header `X-Api-Key` equal to env `WEBHOOK_API_KEY` (constant-time compare, `MessageDigest.isEqual`); otherwise `401`.
- Integration tests use real PostgreSQL and Kafka through Testcontainers (`@ServiceConnection`). Never mock the database or Kafka.
- Domain rules live in domain classes (`RetryPolicy`, `Delivery`, `WebhookSigner`, `UrlPolicy`); controllers, services and repositories stay thin.
- Schema changes only through Flyway migrations; `spring.jpa.hibernate.ddl-auto=validate`.
- Write each test before the code it tests, and commit after every task.

## Review Focus

Failure modes the spec implies that are most likely to bite; each has a test in the task named.

1. Kafka is down when an event is posted: the caller still gets `202` and the event is published once Kafka is back (Task 4).
2. subscription-service is down while delivery-service consumes: the message is not skipped and deliveries appear once it is back (Task 6).
3. A customer endpoint hangs past 5 s or answers with a redirect: recorded as a failed attempt, and other deliveries in the same batch still go out (Task 7).
4. Two requests with the same `Idempotency-Key` arrive at the same moment: one event is stored and both callers get the same id (Task 3).
5. Two delivery-service instances poll at once: each due delivery is claimed by only one (Task 7).

## File Structure

```
pom.xml                         parent, modules, shared versions
Dockerfile                      one multi-stage build, ARG MODULE
docker-compose.yml              postgres, kafka, 3 services, demo-receiver
infra/postgres/init.sql         creates the three databases
demo.sh                         the scripted demo
.github/workflows/ci.yml        mvn -B verify
README.md
<service>/pom.xml
<service>/src/main/java/dev/hookrelay/<name>/...
<service>/src/main/resources/application.yml
<service>/src/main/resources/db/migration/V1__init.sql
<service>/src/test/java/dev/hookrelay/<name>/...
```

Inside a service, group by feature, not by layer: for example `delivery/sending/`, `delivery/consuming/`, `delivery/api/`, `delivery/domain/`.

---

### Task 1: Build skeleton and subscription-service CRUD

**Files:**
- Create: `pom.xml`, `.gitignore`, `.github/workflows/ci.yml`, `subscription-service/pom.xml`
- Create: `subscription-service/src/main/resources/application.yml`, `db/migration/V1__init.sql`
- Create: `subscription-service/src/main/java/dev/hookrelay/subscription/` (`SubscriptionApplication`, `ApiKeyFilter`, `Subscription`, `SubscriptionRepository`, `SubscriptionService`, `SubscriptionController`)
- Test: `subscription-service/src/test/java/dev/hookrelay/subscription/SubscriptionApiIT.java`, `TestcontainersConfig.java`

**Interfaces:**
- Produces: `POST /subscriptions`, `GET /subscriptions?customerId=`, `DELETE /subscriptions/{id}` exactly as in the spec. `SubscriptionService.create(String customerId, String url, Set<String> eventTypes) : Subscription`. Secret format `whsec_` + 64 hex chars from `SecureRandom`.

- [ ] **Step 1: Parent POM, module POM, `.gitignore` (`target/`, `.idea/`, `*.iml`), CI workflow** (checkout, `actions/setup-java` Temurin 21 with Maven cache, `mvn -B verify`).
- [ ] **Step 2: Write the failing integration test** (`@SpringBootTest(webEnvironment = RANDOM_PORT)`, PostgreSQL container):

```java
@Test void createReturns201WithSecret()      // body has id, active=true, secret matches "whsec_[0-9a-f]{64}"
@Test void listOmitsSecret()                 // GET ?customerId=cust_42 -> 1 item, no "secret" field
@Test void deleteDeactivates()               // DELETE -> 204; list shows active=false
@Test void rejectsEmptyEventTypes()          // eventTypes: [] -> 400; 21 items -> 400; blank item -> 400
@Test void rejectsMissingOrWrongApiKey()     // no header -> 401; wrong value -> 401
@Test void healthNeedsNoApiKey()             // GET /actuator/health -> 200
```

- [ ] **Step 3: Run** `mvn -pl subscription-service -am verify`. Expected: FAIL (no application class).
- [ ] **Step 4: Implement** migration (tables `subscriptions`, `subscription_event_types` from the spec), entity, repository, service, controller, `ApiKeyFilter extends OncePerRequestFilter`. In tests set `WEBHOOK_API_KEY=test-key` and `webhook.allow-private-urls=true`.
- [ ] **Step 5: Run** the same command. Expected: 6 tests pass.
- [ ] **Step 6: Commit** `add build skeleton and subscription-service CRUD`.

### Task 2: URL rules and the internal lookup

**Files:**
- Create: `subscription-service/src/main/java/dev/hookrelay/subscription/UrlPolicy.java`, `InvalidUrlException.java`
- Modify: `SubscriptionService.java`, `SubscriptionController.java`, `SubscriptionRepository.java`
- Test: `UrlPolicyTest.java`, extend `SubscriptionApiIT.java`

**Interfaces:**
- Produces: `new UrlPolicy(boolean allowPrivate)`, `void validate(String url)` throwing `InvalidUrlException` (mapped to `400`). Bound to property `webhook.allow-private-urls` (default `false`).
- Produces: `GET /internal/subscriptions?customerId=&eventType=` returning `[{ "id", "url", "secret" }]`, active subscriptions with an exact type match only; a missing parameter gives `400`.

- [ ] **Step 1: Write the failing unit test:**

```java
// allowPrivate = false
assertThrows(InvalidUrlException.class, () -> strict.validate("http://example.com/hook"));     // not https
assertThrows(InvalidUrlException.class, () -> strict.validate("https://127.0.0.1/hook"));      // loopback
assertThrows(InvalidUrlException.class, () -> strict.validate("https://10.0.0.5/hook"));       // site-local
assertThrows(InvalidUrlException.class, () -> strict.validate("https://169.254.169.254/x"));   // link-local
assertThrows(InvalidUrlException.class, () -> strict.validate("https://0.0.0.0/hook"));        // wildcard
assertThrows(InvalidUrlException.class, () -> strict.validate("ftp://example.com/x"));
assertThrows(InvalidUrlException.class, () -> strict.validate("/relative"));
assertThrows(InvalidUrlException.class, () -> strict.validate("https://e.com/" + "a".repeat(2000)));
assertDoesNotThrow(() -> strict.validate("https://93.184.216.34/hook"));
// allowPrivate = true
assertDoesNotThrow(() -> lenient.validate("http://localhost:8090/hook/ok"));
assertThrows(InvalidUrlException.class, () -> lenient.validate("ftp://localhost/x"));
```

Use literal IP addresses in tests so no DNS lookup is needed.

- [ ] **Step 2: Add failing integration tests:** `internalLookupReturnsOnlyActiveExactMatches` (two subscriptions, one deactivated, one for another type: result has exactly one item with `secret`), `internalLookupRequiresBothParams` (`400`).
- [ ] **Step 3: Run** `mvn -pl subscription-service -am verify`. Expected: FAIL (`UrlPolicy` missing).
- [ ] **Step 4: Implement** `UrlPolicy` with `java.net.URI` and `InetAddress.getAllByName` (`isLoopbackAddress`, `isSiteLocalAddress`, `isLinkLocalAddress`, `isAnyLocalAddress`; an unresolvable host is invalid), call it from `SubscriptionService.create`, add the lookup endpoint. Add the code comment `// shortcut: checked at creation only, re-check at send time if untrusted customers can register URLs`.
- [ ] **Step 5: Run** again. Expected: all pass.
- [ ] **Step 6: Commit** `add webhook URL rules and internal subscription lookup`.

### Task 3: event-service intake with idempotency

**Files:**
- Create: `event-service/pom.xml`, `application.yml`, `db/migration/V1__init.sql`
- Create: `event-service/src/main/java/dev/hookrelay/event/` (`EventApplication`, `ApiKeyFilter`, `Event`, `EventRepository`, `EventService`, `EventController`)
- Modify: `pom.xml` (add module)
- Test: `EventApiIT.java`, `TestcontainersConfig.java`

**Interfaces:**
- Produces: `POST /events`, `GET /events/{id}` as in the spec. `EventService.accept(String idempotencyKey, String type, String customerId, JsonNode payload) : AcceptResult` where `record AcceptResult(UUID id, boolean created)`. `Event` has a nullable `publishedAt` and `markPublished(Instant now)`.

- [ ] **Step 1: Write the failing integration test:**

```java
@Test void acceptsNewEvent()            // 202, body.id is a UUID; GET /events/{id} -> published=false, payload round-trips incl. "näïve ✓"
@Test void sameKeyReturnsOriginal()     // second POST, same Idempotency-Key, different body -> 200, same id; table has 1 row
@Test void concurrentSameKeyStoresOne() // 8 threads post the same key at once -> every response has the same id; 1 row
@Test void validates()                  // missing Idempotency-Key, 256-char key, blank type, 101-char customerId, payload not an object, payload > 64 KB -> 400 each
@Test void unknownIdIs404()
@Test void requiresApiKey()             // 401
```

- [ ] **Step 2: Run** `mvn -pl event-service -am verify`. Expected: FAIL.
- [ ] **Step 3: Implement.** `payload` column is `jsonb` mapped with `@JdbcTypeCode(SqlTypes.JSON)`. For the concurrent case: insert, and on `DataIntegrityViolationException` for the unique key read the existing row in a new transaction and return it with `created = false`.
- [ ] **Step 4: Run** again. Expected: 6 pass.
- [ ] **Step 5: Commit** `add event-service intake with idempotency keys`.

### Task 4: Outbox relay to Kafka

**Files:**
- Create: `event-service/src/main/java/dev/hookrelay/event/outbox/` (`OutboxRelay`, `EventMessage`, `KafkaTopicConfig`)
- Modify: `EventRepository.java`, `application.yml`, `event-service/pom.xml` (Kafka starter and test artifacts)
- Test: `OutboxRelayIT.java`; add a Kafka container to `TestcontainersConfig.java`

**Interfaces:**
- Produces: `record EventMessage(UUID id, String type, String customerId, JsonNode payload, Instant createdAt)`, sent as JSON to topic `webhook.events` with key `id.toString()`. `OutboxRelay.publishPending() : int` (number published), also run by `@Scheduled(fixedDelayString = "${webhook.relay.interval:1s}")`. `NewTopic` bean: 3 partitions, 1 replica.
- Consumes: `Event.markPublished(Instant)` from Task 3.

- [ ] **Step 1: Write the failing test** (scheduling disabled in tests with `webhook.relay.interval=1h`; call `publishPending()` directly):

```java
@Test void publishesPendingOldestFirst()     // 3 events -> returns 3; consumer reads 3 records, keys = ids, JSON has all five fields; published_at set
@Test void secondRunPublishesNothing()       // returns 0
@Test void kafkaDownLeavesEventUnpublished() // relay built with a KafkaTemplate pointing at localhost:1 and max.block.ms=500
                                             // -> publishPending() returns 0 without throwing, published_at stays null;
                                             // the normal relay then returns 1
@Test void batchIsAtMost100()                // 150 events -> first call 100, second call 50
```

- [ ] **Step 2: Run** `mvn -pl event-service -am verify`. Expected: FAIL.
- [ ] **Step 3: Implement.** Repository query: native `select * from events where published_at is null order by created_at limit 100 for update skip locked`. In one transaction: for each row `kafkaTemplate.send(...).get(5, SECONDS)`, then `markPublished`. Stop the batch at the first send failure, log it, and let rows already marked commit. Producer config: `acks=all`, `enable.idempotence=true`.
- [ ] **Step 4: Run** again. Expected: all pass.
- [ ] **Step 5: Commit** `publish events to Kafka through an outbox relay`.

### Task 5: delivery-service domain rules

**Files:**
- Create: `delivery-service/pom.xml`, `application.yml`
- Create: `delivery-service/src/main/java/dev/hookrelay/delivery/domain/` (`RetryPolicy`, `WebhookSigner`, `Delivery`, `DeliveryStatus`)
- Modify: `pom.xml` (add module)
- Test: `RetryPolicyTest.java`, `WebhookSignerTest.java`, `DeliveryTest.java`

**Interfaces:**
- Produces:
  - `new RetryPolicy(List<Duration> delays)`; `int maxAttempts()` = `delays.size() + 1`; `Optional<Instant> nextAttemptAt(int failedAttempts, Instant now)`, empty when `failedAttempts >= maxAttempts()`. Bound to `webhook.retry.delays` (default `10s,1m,5m,30m,2h`); an empty list is rejected at startup.
  - `static String WebhookSigner.sign(String secret, long timestampSeconds, byte[] body)`: lower-case hex of HMAC-SHA256 over `timestamp + "."` (UTF-8) followed by the body bytes.
  - `Delivery` (plain class here, JPA annotations come in Task 6): `static Delivery pending(UUID eventId, UUID subscriptionId, String customerId, String eventType, String url, String secret, String payloadJson, Instant eventCreatedAt, Instant now)`; `void leaseUntil(Instant until)`; `void recordSuccess(Instant now)`; `void recordFailure(RetryPolicy policy, Instant now)`; `void resend(Instant now)` throwing `IllegalStateException` when `PENDING`; getters `status()`, `attemptCount()`, `nextAttemptAt()`, `deliveredAt()`.
  - `enum DeliveryStatus { PENDING, DELIVERED, DEAD }`.

- [ ] **Step 1: Write the failing tests:**

```java
// RetryPolicyTest, policy = 10s,1m,5m,30m,2h, now = T
assertEquals(6, policy.maxAttempts());
assertEquals(Optional.of(T.plusSeconds(10)),   policy.nextAttemptAt(1, T));
assertEquals(Optional.of(T.plusSeconds(7200)), policy.nextAttemptAt(5, T));
assertEquals(Optional.empty(),                 policy.nextAttemptAt(6, T));
assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(List.of()));

// WebhookSignerTest
assertEquals("6add9406a60776b9a452b1dfd4c60cfc5b1e747e23fa737a7669cece0ab53562",
    WebhookSigner.sign("whsec_test", 1766217600L, "{\"id\":\"evt_1\"}".getBytes(UTF_8)));
assertNotEquals(sign("whsec_test", 1766217600L, "é".getBytes(UTF_8)),
                sign("whsec_test", 1766217600L, "é".getBytes(ISO_8859_1)));

// DeliveryTest
pending          -> status PENDING, attemptCount 0, nextAttemptAt == now
recordFailure x1 -> PENDING, attemptCount 1, nextAttemptAt == now + 10s
recordFailure x6 -> DEAD, attemptCount 6
recordSuccess    -> DELIVERED, deliveredAt == now, attemptCount incremented
resend on DEAD or DELIVERED -> PENDING, attemptCount 0, nextAttemptAt == now, deliveredAt null
resend on PENDING -> IllegalStateException
```

- [ ] **Step 2: Run** `mvn -pl delivery-service -am test`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** the four classes with `javax.crypto.Mac` and `java.util.HexFormat`.
- [ ] **Step 4: Run** again. Expected: all pass.
- [ ] **Step 5: Commit** `add delivery domain rules: retry policy, signer, delivery state`.

### Task 6: Consume events and fan out to deliveries

**Files:**
- Create: `delivery-service/src/main/resources/db/migration/V1__init.sql`
- Create: `delivery-service/src/main/java/dev/hookrelay/delivery/` (`DeliveryApplication`, `ApiKeyFilter`), `consuming/` (`EventMessage`, `EventConsumer`, `DeliveryFanout`, `SubscriptionClient`, `SubscriptionTarget`, `KafkaConsumerConfig`), `domain/DeliveryRepository.java`
- Modify: `domain/Delivery.java` (JPA mapping), `application.yml`
- Test: `FanoutIT.java`, `TestcontainersConfig.java`

**Interfaces:**
- Consumes: `EventMessage` JSON from Task 4 (declare the same record here; services share no code). `GET /internal/subscriptions` from Task 2.
- Produces: `SubscriptionClient.findMatching(String customerId, String eventType) : List<SubscriptionTarget>` with `record SubscriptionTarget(UUID id, String url, String secret)`, built on `RestClient`, base URL `webhook.subscription-service.url`, sends `X-Api-Key`. `DeliveryFanout.createDeliveries(EventMessage) : int` (rows actually inserted). Tables `deliveries` and `delivery_attempts` exactly as in the spec.

- [ ] **Step 1: Write the failing test.** subscription-service is a JDK `HttpServer` started by the test whose response and status the test can change; events are produced with a `KafkaTemplate`; assertions poll with Awaitility (already in the Boot test starter).

```java
@Test void createsOneDeliveryPerSubscription()   // 2 targets -> 2 rows: PENDING, attempt_count 0, url/secret/payload/event_created_at copied
@Test void duplicateMessageCreatesNothing()      // same event produced twice -> still 2 rows
@Test void noSubscriptionsCreatesNothing()       // [] -> 0 rows, and a later event is still processed
@Test void waitsWhileSubscriptionServiceIsDown() // stub answers 503 for 5 s, then 200 -> rows appear afterwards; nothing skipped
@Test void skipsUnparseableMessage()             // produce "not json", then a valid event -> the valid event's rows appear
@Test void sendsApiKeyToSubscriptionService()    // stub saw X-Api-Key: test-key
```

- [ ] **Step 2: Run** `mvn -pl delivery-service -am verify`. Expected: FAIL.
- [ ] **Step 3: Implement.** Insert with native `insert ... on conflict (event_id, subscription_id) do nothing`. `KafkaConsumerConfig`: `DefaultErrorHandler` with `new FixedBackOff(2000L, FixedBackOff.UNLIMITED_ATTEMPTS)`; value deserializer wrapped in `ErrorHandlingDeserializer`, and deserialization exceptions registered as not retryable so they are logged and skipped. Group id `delivery-service`, `auto-offset-reset=earliest`.
- [ ] **Step 4: Run** again. Expected: 6 pass plus Task 5's tests.
- [ ] **Step 5: Commit** `consume events and create one delivery per subscription`.

### Task 7: Poller, signed sending, attempt log

**Files:**
- Create: `delivery-service/src/main/java/dev/hookrelay/delivery/sending/` (`DeliveryPoller`, `DeliveryClaimer`, `WebhookSender`, `AttemptResult`, `DeliveryRecorder`, `DeliveryAttempt`, `DeliveryAttemptRepository`)
- Modify: `domain/DeliveryRepository.java`, `application.yml`
- Test: `SendingIT.java`

**Interfaces:**
- Consumes: `Delivery`, `RetryPolicy`, `WebhookSigner` from Task 5.
- Produces:
  - `DeliveryClaimer.claimDue(Instant now, int limit) : List<Delivery>`: one transaction, `FOR UPDATE SKIP LOCKED`, each claimed row leased 60 s.
  - `WebhookSender.send(Delivery, Instant now) : AttemptResult` with `record AttemptResult(Integer responseStatus, String error, long durationMs)` and `boolean success()` (status 200 to 299). Never throws.
  - `DeliveryRecorder.record(UUID deliveryId, AttemptResult, Instant now)`: one transaction, inserts a `delivery_attempts` row and calls `recordSuccess` or `recordFailure`.
  - `DeliveryPoller.pollOnce() : int` (number claimed), also `@Scheduled(fixedDelayString = "${webhook.poller.interval:1s}")`; claims up to 50 and submits each to `Executors.newVirtualThreadPerTaskExecutor()` without waiting.

- [ ] **Step 1: Write the failing test.** Customer endpoints are a JDK `HttpServer` in the test with paths `/ok` (200), `/fail` (500), `/hang` (sleeps 8 s), `/redirect` (302 to `/ok`), each recording the requests it receives. Scheduling is disabled; the test calls `pollOnce()`. Retry delays in tests: `1s,1s`.

```java
@Test void deliversWithSignedRequest()
// /ok receives 1 POST; Content-Type application/json; X-Webhook-Id == eventId; X-Webhook-Timestamp is unix seconds;
// X-Webhook-Signature == "v1=" + WebhookSigner.sign(secret, timestamp, receivedBodyBytes);
// body JSON == {"id","type","createdAt","data"} with data equal to the payload;
// row DELIVERED; 1 attempt row: attempt_number 1, response_status 200, error null
@Test void failureSchedulesRetryThenDead()
// /fail with delays 1s,1s: after 3 polls (waiting between) -> DEAD, attempt_count 3, 3 attempt rows with response_status 500
@Test void redirectIsAFailureAndNotFollowed()   // /redirect: attempt has status 302; /ok received nothing
@Test void hangingEndpointDoesNotBlockOthers()
// one delivery to /hang, one to /ok, one pollOnce(): /ok is DELIVERED within 2 s;
// /hang gets an attempt with response_status null, error non-null, duration_ms between 4500 and 6500
@Test void connectionRefusedIsAFailure()        // url on a closed port -> attempt with error, status still PENDING
@Test void twoClaimersNeverShareADelivery()
// 40 due rows; two threads call claimDue(now, 50) at the same time -> the two lists are disjoint and together hold 40
@Test void leasedDeliveryIsNotClaimedAgain()    // claimDue twice in a row -> second list is empty
```

- [ ] **Step 2: Run** `mvn -pl delivery-service -am verify`. Expected: FAIL.
- [ ] **Step 3: Implement.** `WebhookSender` uses one shared `java.net.http.HttpClient` (`connectTimeout` 2 s, `followRedirects(NEVER)`) and a per-request `timeout` of 5 s. Serialize the body to bytes once and sign those same bytes. Truncate `error` to 500 characters. Add the code comment `// shortcut: no per-endpoint concurrency cap, add one when a single customer can have thousands of due deliveries`.
- [ ] **Step 4: Run** again. Expected: 7 pass plus earlier tests.
- [ ] **Step 5: Commit** `send due deliveries with signatures, retries and an attempt log`.

### Task 8: Delivery read API and resend

**Files:**
- Create: `delivery-service/src/main/java/dev/hookrelay/delivery/api/` (`DeliveryController`, `DeliveryView`, `AttemptView`)
- Modify: `domain/DeliveryRepository.java`
- Test: `DeliveryApiIT.java`

**Interfaces:**
- Consumes: `Delivery.resend(Instant)` from Task 5, repositories from Tasks 6 and 7.
- Produces: `GET /deliveries`, `GET /deliveries/{id}`, `POST /deliveries/{id}/resend` as in the spec. `DeliveryView` fields: `id, eventId, subscriptionId, customerId, eventType, url, status, attemptCount, nextAttemptAt, createdAt, deliveredAt`, plus `attempts` on the single-item endpoint. No `secret`, no `payload`.

- [ ] **Step 1: Write the failing test:**

```java
@Test void listFiltersAndPages()       // 25 rows: default page has 20, newest first; size=500 -> 100 max; eventId, customerId and status filters each narrow the result
@Test void detailShowsAttemptsOldestFirstAndNoSecret()
@Test void resendDeadDelivery()        // 200; row PENDING, attempt_count 0; old attempt rows still present
@Test void resendDeliveredDelivery()   // 200; PENDING
@Test void resendPendingIs409()
@Test void unknownIdIs404()            // for both GET and resend
@Test void requiresApiKey()            // 401
```

- [ ] **Step 2: Run** `mvn -pl delivery-service -am verify`. Expected: FAIL.
- [ ] **Step 3: Implement.** Map `IllegalStateException` from `resend` to `409`.
- [ ] **Step 4: Run** again. Expected: all pass.
- [ ] **Step 5: Commit** `add delivery log API and resend`.

### Task 9: demo-receiver, containers, demo script, README

**Files:**
- Create: `demo-receiver/pom.xml`, `demo-receiver/src/main/java/dev/hookrelay/receiver/` (`ReceiverApplication`, `HookController`, `AdminController`, `ReceiverState`), `application.yml`
- Create: `Dockerfile`, `docker-compose.yml`, `infra/postgres/init.sql`, `demo.sh`, `README.md`, `.dockerignore`
- Modify: `pom.xml` (add module)
- Test: `demo-receiver/src/test/java/dev/hookrelay/receiver/HookControllerTest.java`

**Interfaces:**
- Consumes: every HTTP endpoint from Tasks 1 to 8; the signature format from Task 5 (re-implemented here in a few lines, since a real customer would not share our code).
- Produces: the four receiver endpoints in the spec; `docker compose up --build` as the only start command.

- [ ] **Step 1: Write the failing test** (`@SpringBootTest` with `MockMvc`):

```java
@Test void okAcceptsValidSignature()      // after PUT /admin/secrets/ok -> POST /hook/ok signed correctly -> 200
@Test void okRejectsBadSignature()        // 401; also 401 when no secret is registered
@Test void flakyFailsUntilSwitchedOff()   // 500 at start; POST /admin/flaky?fail=false -> 200 with a valid signature
```

- [ ] **Step 2: Run** `mvn -pl demo-receiver -am verify`. Expected: FAIL. Implement, run again, expected: 3 pass.
- [ ] **Step 3: Write `Dockerfile`** (stage 1: Maven with JDK 21 image, `mvn -pl ${MODULE} -am package -DskipTests`; stage 2: `eclipse-temurin:21-jre`, non-root user, runs the jar) **and `docker-compose.yml`**: `postgres:17` with `init.sql` mounted and a `pg_isready` healthcheck; the official `apache/kafka` image in KRaft mode, pinned to the newest 4.x tag that is at least 7 days old, with a healthcheck; the four apps with `depends_on: condition: service_healthy`, `WEBHOOK_API_KEY=demo-key`, `WEBHOOK_ALLOW_PRIVATE_URLS=true`, `WEBHOOK_RETRY_DELAYS=2s,4s,8s,16s,32s`, and service-name hosts for the database, Kafka and `webhook.subscription-service.url`.
- [ ] **Step 4: Write `demo.sh`** following the steps in the spec's "Running and demo" section, with `set -euo pipefail`, receiver URLs `http://demo-receiver:8090/hook/ok` and `/hook/flaky`, and a final check that exits non-zero unless both deliveries are `DELIVERED`, the flaky one has more than one attempt, and the repeated `Idempotency-Key` produced no third delivery. Parse JSON with `grep` and `sed` only (do not assume `jq` is installed).
- [ ] **Step 5: Verify end to end.** Run `docker compose up --build -d`, wait for health, run `bash demo.sh`. Expected: exit code 0 and the final line `DEMO OK`. Then `docker compose down -v`.
- [ ] **Step 6: Write `README.md`**: the problem in three sentences, the diagram from the spec, how to run the demo, the design decisions worth asking about (outbox, idempotency keys, at-least-once, lease, signature), the known limits from the spec, and how to run the tests.
- [ ] **Step 7: Run** `mvn -B verify` at the root. Expected: BUILD SUCCESS for all four modules.
- [ ] **Step 8: Commit** `add demo receiver, compose setup, demo script and README`.

---

## After the plan

Not part of this plan, in the order I would do them: push to GitHub and confirm the CI run is green; Kubernetes manifests; auto-disable of dead endpoints; per-endpoint concurrency cap; Swagger UI.
