# Spring Idempotency Kit

A lightweight, production-ready idempotency solution for Spring Boot 4.x applications.

Prevents duplicate operations in distributed systems — double payments, repeated API calls, message retries, webhook duplication — by ensuring methods execute **exactly once** for a given key.

<p align="center">
  <img src="docs/images/demo.svg" alt="Demo of idempotent API calls" width="780"/>
</p>

## Features

- **Annotation-driven** — add `@Idempotent` to any Spring-managed method
- **Dual key resolution** — SpEL expressions or HTTP headers
- **Redis-backed** with distributed locking via `SET NX`
- **Concurrent request handling** — configurable REJECT (409) or WAIT (with exponential backoff) strategy
- **Failure strategies** — FAIL_OPEN (default) continues without idempotency on Redis outage, FAIL_CLOSED rejects requests
- **Response caching** — repeated calls return the cached result without re-execution
- **Request fingerprinting** — optionally reject replays that reuse a key with a different request payload (SHA-256 of the method arguments) → **422**
- **Configurable TTL** — per-method or global defaults
- **Micrometer metrics** — 14 metrics covering cache hits/misses, lock lifecycle, execution timing, storage errors, serialization failures, request mismatches, wait duration, and key count
- **Auto-configuration** — zero boilerplate setup with Spring Boot

## Requirements

- Java 21+
- Spring Boot 4.x (on Spring Boot 3, stay on version 1.2.0; with Maven, add `<classifier>plain</classifier>` to that dependency)
- Redis
- A Jackson 3 `ObjectMapper` bean: web apps already have one, other apps need `spring-boot-starter-jackson`

### Upgrading from 1.x

- Versions 2.x require Spring Boot 4 and Jackson 3 (`tools.jackson` packages).
- Use 2.0.1 or later: entries that 1.x stored in Redis stay readable, and their request hashes still match, under default Jackson settings. If you customized how values are serialized, test with real cached entries before upgrading.
- The jar no longer has the `plain` classifier. If you added `<classifier>plain</classifier>` to get 1.x working, remove it.

### Upgrading from 2.0.0

Entries that 2.0.0 stored behave differently until they expire:

- With `requestMatch = REQUIRE`, a retry gets **422** if its arguments contain an emoji (or another character outside the Basic Multilingual Plane), a `java.time.Year`, a `java.sql.Date`, a date field marked `@JsonFormat(shape = STRING)`, or a getter such as `getURL()` (two capitals in a row). The same applies while 2.0.0 and 2.0.1 instances run side by side.
- A cached `ResponseEntity` is replayed with its status and body, but without headers.
- A cached result with a getter such as `getURL()` is replayed with that field empty.

## Quick Start

### 1. Add the dependency

```kotlin
// build.gradle.kts
dependencies {
    implementation("io.github.atlancia-labs:spring-idempotency-kit:2.0.1")
}
```

### 2. Configure Redis

```yaml
spring:
  data:
    redis:
      host: localhost
      port: 6379
```

### 3. Annotate your methods

**SpEL-based key** — extract from method arguments:

```java
@Idempotent(key = "#request.id")
public PaymentResponse processPayment(PaymentRequest request) {
    // executed once per unique request.id
}
```

**Header-based key** — extract from HTTP header:

```java
@Idempotent(headerName = "Idempotency-Key")
public OrderResponse createOrder(OrderRequest request) {
    // executed once per unique Idempotency-Key header value
}
```

## How It Works

1. The idempotency key is resolved (SpEL expression or HTTP header)
2. If a cached result exists for the key — return it immediately
3. If no cache — acquire a distributed lock via Redis `SET NX`
4. Execute the method, serialize the result, store it with TTL
5. Release the lock
6. If the method throws an exception — release the lock, **do not cache** (allows retries)

Anything the method **returns** is cached, including a `ResponseEntity` with an error status. Throw an exception if the caller should be able to retry. A replayed `ResponseEntity` keeps its status, body and headers, except `Set-Cookie`, which is never cached.

## Concurrent Request Handling

When a second request arrives while the first is still executing:

| Strategy | Behavior |
|----------|----------|
| `REJECT` (default) | Immediately throws `IdempotencyConflictException` → **409 Conflict** |
| `WAIT` | Polls Redis with exponential backoff (100ms → 1s) until the first request completes, then returns the cached result. Throws 409 on timeout. |

```java
@Idempotent(headerName = "Idempotency-Key", onConcurrent = ConcurrentStrategy.WAIT)
public Response slowOperation(Request request) {
    // second concurrent request will wait for this to finish
}
```

## Configuration

All properties are optional with sensible defaults:

```yaml
spring:
  idempotency:
    default-ttl: 24                        # TTL value (default: 24)
    default-time-unit: hours               # TTL unit (default: hours)
    default-on-concurrent: reject          # REJECT or WAIT (default: reject)
    default-on-failure: fail-open          # FAIL_OPEN or FAIL_CLOSED (default: fail-open)
    default-request-match: skip            # REQUIRE or SKIP (default: skip)
    key-prefix: "idempotency:"             # Redis key prefix (default: "idempotency:")
    lock-timeout: 30s                      # Distributed lock TTL (default: 30s)
    wait-timeout: 10s                      # Max wait time for WAIT strategy (default: 10s)
    wait-poll-initial-interval: 100ms      # Initial poll interval (default: 100ms)
    wait-poll-max-interval: 1s             # Max poll interval after backoff (default: 1s)
```

Per-method overrides via annotation:

```java
@Idempotent(key = "#id", ttl = 1, timeUnit = TimeUnit.MINUTES)
public Response shortLivedOperation(String id) { ... }

@Idempotent(key = "#id", onFailure = FailureStrategy.FAIL_CLOSED)
public Response criticalPayment(String id) { ... }

@Idempotent(key = "#request.id", requestMatch = RequestMatchStrategy.REQUIRE)
public Response guardedPayment(PaymentRequest request) {
    // reusing the same key with a different request body → 422
}
```

### Request payload matching

With `requestMatch = REQUIRE` (or `default-request-match: require` globally), a cache hit additionally verifies that a SHA-256 hash of the current method arguments equals the hash stored with the original request. If they differ, the call is rejected with **422 Unprocessable Entity** instead of silently returning the original response — mirroring the behavior mandated by the IETF `Idempotency-Key` draft and Stripe.

- Hashing covers **all method arguments** serialized as canonical JSON (map entries ordered by key for stability).
- Disabled by default (`SKIP`), so existing behavior is unchanged.
- Entries cached before matching was enabled store no hash and are never rejected.

## Error Handling

| Scenario | Behavior |
|----------|----------|
| Key resolves to `null` | `IdempotencyKeyException` → **400 Bad Request** |
| Missing HTTP header | `IdempotencyKeyException` → **400 Bad Request** |
| Both `key` and `headerName` set (or neither) | `IdempotencyConfigurationException` at invocation |
| Concurrent duplicate (REJECT) | `IdempotencyConflictException` → **409 Conflict** |
| Concurrent duplicate (WAIT, timeout) | `IdempotencyConflictException` → **409 Conflict** |
| Key reused with a different request payload (requestMatch REQUIRE) | `IdempotencyMismatchException` → **422 Unprocessable Entity** |
| Method throws exception | Lock released, result **not cached**, exception propagates |
| Redis unavailable (FAIL_OPEN) | Method executes normally without idempotency, warning logged |
| Redis unavailable (FAIL_CLOSED) | `IdempotencyStorageException` → **503 Service Unavailable** |

Error responses use RFC 7807 Problem Detail format via `@RestControllerAdvice`.

## Customization

### Custom storage backend

Redis is the provided implementation, but the library is fully storage-agnostic. Any backend that supports atomic compare-and-set and TTL-based expiry (e.g. PostgreSQL with advisory locks, DynamoDB with conditional writes, Hazelcast) can be used by implementing `IdempotencyStorage` and registering it as a Spring bean — the auto-configuration backs off automatically:

```java
@Bean
public IdempotencyStorage customStorage() {
    return new MyIdempotencyStorage();
}
```

```java
public interface IdempotencyStorage {
    Optional<IdempotencyResult> get(String key);
    String acquireLock(String key, Duration lockTtl);  // returns lock token, or null if already held
    void store(String key, IdempotencyResult result, Duration ttl);
    void releaseLock(String key, String lockToken);     // token-aware release
    default long keyCount() { return -1; }             // override to enable idempotency.keys.count gauge
}
```

**Contract requirements for implementors:**

| Method | Requirement |
|--------|-------------|
| `acquireLock` | Must be atomic (compare-and-set). Return a unique token on success, `null` if the lock is already held. The lock **must expire** after `lockTtl` to handle node crashes — if the holder dies without calling `releaseLock`, the lock must free itself automatically. |
| `releaseLock` | Must be token-aware: only release the lock if the stored token matches the one provided. This prevents a late-arriving crashed node from releasing a lock now held by a different request. |
| `store` | Must persist the result with the given TTL. Entries should expire automatically so stale keys don't accumulate. |
| `get` | Must return `Optional.empty()` when no result is stored for the key (including after TTL expiry). |

## Metrics

When your application has a Micrometer `MeterRegistry` (for example through Spring Boot Actuator), the following metrics are recorded automatically:

| Metric | Type | Tags | Description |
|--------|------|------|-------------|
| `idempotency.cache.hit` | Counter | `key_prefix` | Cached result returned |
| `idempotency.cache.miss` | Counter | `key_prefix` | No cached result, method executed |
| `idempotency.lock.acquired` | Counter | `key_prefix` | Distributed lock acquired |
| `idempotency.lock.rejected` | Counter | `key_prefix` | Lock already held by another request |
| `idempotency.lock.release.failure` | Counter | `key_prefix` | Lock release failed after execution (e.g. Redis connectivity blip) |
| `idempotency.execution` | Timer | `key_prefix` | Method execution duration |
| `idempotency.execution.error` | Counter | `key_prefix`, `exception` | Method threw an exception (tagged by exception class name) |
| `idempotency.failopen` | Counter | `key_prefix`, `phase` | Fail-open fallback triggered (`phase`: `cache` or `lock`) |
| `idempotency.conflict` | Counter | `key_prefix`, `strategy` | Conflict response returned (`strategy`: `reject`, `wait_timeout`, or `wait_interrupted`) |
| `idempotency.storage.error` | Counter | `key_prefix`, `phase` | Storage layer failure (`phase`: `cache`, `lock`, or `store`) — fires regardless of fail-open/fail-closed |
| `idempotency.wait.duration` | Timer | `key_prefix` | Time spent polling in WAIT concurrent strategy |
| `idempotency.serialization.error` | Counter | `key_prefix` | Failed to serialize or deserialize a cached result |
| `idempotency.mismatch` | Counter | `key_prefix` | Idempotency key reused with a request payload that doesn't match the stored one (requestMatch REQUIRE) |
| `idempotency.keys.count` | Gauge | `key_prefix` | Number of idempotency keys currently stored (Redis uses SCAN; custom implementations can override `keyCount()`) |

## Architecture

<p align="center">
  <img src="docs/images/architecture.svg" alt="Architecture diagram" width="780"/>
</p>

## License
Apache-2.0

---

Built by [Atlancia Labs](https://www.linkedin.com/company/atlancia-labs) — Senior Backend & DevOps consulting, remote.
