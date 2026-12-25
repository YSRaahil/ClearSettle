# ClearSettle

**Idempotent FinTech Clearing Engine**: a Spring Boot REST API for wallet-to-wallet transfers that stay correct when clients retry and requests race each other.

[Live deployment](https://16.4.9.61.sslip.io/) · [Swagger UI](https://16.4.9.61.sslip.io/swagger-ui/index.html) · [Health](https://16.4.9.61.sslip.io/actuator/health)

ClearSettle moves balances between internal wallets. It is a backend engineering project, not a banking platform: it has no connection to real banks or payment networks and holds no regulatory certification.

## Highlights

- **Idempotent payments and refunds**, backed by PostgreSQL unique constraints
- **Concurrency control** with pessimistic wallet locks acquired in a fixed order
- **Atomic transfers**: debit, credit and ledger record commit or roll back together
- **Stateless JWT security** with BCrypt hashing and two roles
- **Per-user rate limiting** in Redis
- **Rule-based risk scoring** with advisory AI explanations and officer review

## User stories

### 1. Safe payment retry

*As a wallet user on an unstable network, I want to retry a payment safely, so that I am never charged twice.*

**ClearSettle's answer:** an `Idempotency-Key` header, a request hash and a unique constraint per sender and key, with Redis as a response cache.

**Risk handled:** two identical requests can both pass the first key lookup. The key is checked again after the wallets are locked, and if an insert still collides, the stored result is replayed.

### 2. No overspending

*As a wallet owner, I want simultaneous payments checked against my real balance, so that I cannot spend the same money twice.*

**ClearSettle's answer:** pessimistic wallet locks, with the debit, credit and transaction record in one database transaction.

**Risks handled:** two users paying each other can deadlock, so wallets are locked in UUID order. A wallet loaded before locking could carry a stale balance, so only its ID is read first.

### 3. One refund per payment

*As a payment receiver, I want to refund a payment in full, so that the sender gets the money back exactly once.*

**ClearSettle's answer:** a separate `REFUND` transaction linked to the original, with a unique constraint on that link.

**Risk handled:** refund requests with different keys can arrive together. Wallet locks, a second lookup and the unique constraint allow only one to succeed.

## Architecture

```mermaid
flowchart LR
    C[Client] -->|HTTPS| N[Nginx]
    N --> S["Spring Security<br/>JWT filter, rate limiter"]
    S --> API[REST controllers]
    API --> SV["Services<br/>payments, refunds, compliance"]
    SV --> PG[("PostgreSQL<br/>source of truth")]
    SV --> R[("Redis<br/>payment response cache")]
    S --> R
    SV -.->|async explanation| AI[Groq LLM]
```

The dotted path runs only after a compliance assessment is created (see [Compliance](#compliance-scoring-and-review)).

## How payments work

A client that times out cannot know whether its payment went through, so it retries. Without protection, that retry can move the money twice. ClearSettle requires an `Idempotency-Key` header and treats all requests with the same sender and key as one logical payment.

```mermaid
sequenceDiagram
    participant C as Client
    participant S as PaymentService
    participant R as Redis
    participant DB as PostgreSQL

    C->>S: POST /api/payments with Idempotency-Key
    S->>R: Look up cached response
    alt Cache hit
        R-->>S: Request hash and response
        S-->>C: Replay if hash matches, else 409
    else Cache miss
        S->>DB: Find by sender and key
        alt Already recorded
            S-->>C: Replay if hash matches, else 409
        else New request
            S->>DB: Begin transaction
            S->>DB: Lock both wallets in UUID order
            S->>DB: Check the key again
            S->>DB: Check balance, debit, credit, insert record
            S->>DB: Commit
            S->>R: Cache response for 24 hours
            S-->>C: 200 OK
        end
    end
```

| Safeguard | What it does |
|---|---|
| Unique constraint on `(sender_user_id, idempotency_key)` | The durable guarantee against duplicate records |
| SHA-256 request hash | Covers receiver wallet ID, normalized amount and trimmed description, so a reused key with different data is rejected |
| `SELECT ... FOR UPDATE` on both wallets | Stops concurrent payments from spending the same balance |
| Deterministic lock order | Reduces deadlock risk when two users pay each other at once |
| Second key check under lock | Catches a duplicate that committed while this request was waiting |
| `CHECK (balance >= 0)` | Database-level backstop against overdraft |

Redis is only a fast path. The response is cached after the database commit, and a failed cache read or write falls back to PostgreSQL. Failed payments are rolled back without a record, so the same key can be retried.

Money is stored as `NUMERIC(19,4)`. The wallet entity also carries a JPA `@Version` field.

## Refunds

`POST /api/v1/refunds/{transactionId}` performs a **full refund** of a completed payment.

- Only the original receiver can initiate it, and needs enough balance to cover it.
- The refund is a separate `REFUND` transaction linked through `original_transaction_id`.
- A unique constraint on that column allows at most one refund per payment.
- Wallets are locked in the same order as for payments, and the reversal is atomic.
- Retrying with the same key and reason replays the result from PostgreSQL.

Use a new idempotency key for every operation. Payments and refunds sent by the same user share one key space. Reusing a payment key for a refund fails with a `409` concurrency message, and retrying with that key will not succeed.

## Security and rate limiting

- Passwords are hashed with BCrypt, and emails are stored in lowercase.
- JWTs are signed, stateless and valid for 24 hours.
- Roles are `ROLE_USER` and `ROLE_COMPLIANCE_OFFICER`. Registration always creates a `ROLE_USER`.
- Registration also creates a wallet with a starting balance of 50,000.

Authenticated users are limited to **15 requests per 60-second fixed window**, using Redis `INCR` with an expiry set on the first request. Excess requests get `429` with `Retry-After`. If the limiter cannot connect to Redis, authenticated requests get `503`. Anonymous requests, including login and registration, are not limited by this filter.

## Compliance scoring and review

A deterministic service scores completed payments:

| Indicator | Points |
|---|---:|
| INR amount of 25,000 or more | +30 |
| INR amount from 10,000 to below 25,000 | +15 |
| Sender's first completed payment | +20 |
| More than 5 completed payments within 10 minutes | +25 |

Scores are capped at 100 and classified as `LOW` (below 30), `MEDIUM` (30 to 59) or `HIGH` (60 and above). A payment is not assessed twice. With the current indicators the highest reachable score is 55, because a first payment cannot also be one of more than five recent payments, so no payment reaches `HIGH`.

When an assessment is created, an asynchronous listener asks `llama-3.3-70b-versatile` (through Spring AI and Groq's OpenAI-compatible API) to explain it. The score comes only from the rules. The model is instructed not to invent evidence or change or override the score, its text is stored separately, and it is advisory. The executor is small and bounded (1 core thread, 2 maximum, queue of 50).

**Scope:** the payment flow does not call the scoring service, and no HTTP endpoint creates an assessment. The API can retrieve an existing assessment and record an officer's `APPROVED` or `REJECTED` decision, once. A review does not change the underlying transaction or any balance.

## API

| Method | Endpoint | Access | Purpose |
|---|---|---|---|
| `POST` | `/api/auth/register` | Public | Register a user |
| `POST` | `/api/auth/login` | Public | Log in |
| `GET` | `/api/wallets/me` | JWT | Own wallet |
| `GET` | `/api/wallets/me/balance` | JWT | Own balance (same response shape as above) |
| `POST` | `/api/payments` | JWT, `Idempotency-Key` | Send a payment |
| `POST` | `/api/v1/refunds/{transactionId}` | JWT, `Idempotency-Key` | Refund a payment |
| `GET` | `/api/v1/compliance/{assessmentId}` | Compliance officer | Retrieve an assessment |
| `PATCH` | `/api/v1/compliance/{assessmentId}/review` | Compliance officer | Review an assessment |

Send the token as `Authorization: Bearer <accessToken>`. Idempotency keys can be up to 100 characters.

### Register or log in

Both endpoints take the same body. Registration requires a password of 8 to 72 characters and returns `201`; login returns `200`.

```json
{ "email": "user@example.com", "password": "a-strong-password" }
```

```json
{ "accessToken": "<jwt>", "tokenType": "Bearer", "expiresIn": 86400 }
```

### Wallet

```json
{
  "walletId": "<uuid>",
  "balance": 50000.0000,
  "version": 0,
  "createdAt": "<timestamp>",
  "updatedAt": "<timestamp>"
}
```

### Payment

```bash
curl -X POST http://localhost:8080/api/payments \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: order-1001" \
  -H "Content-Type: application/json" \
  -d '{"receiverWalletId":"<uuid>","amount":1250.50,"description":"Invoice 1001"}'
```

The amount must be positive, with at most 15 integer and 4 decimal digits. `description` is optional (255 characters).

```json
{
  "transactionId": "<uuid>",
  "senderWalletId": "<uuid>",
  "receiverWalletId": "<uuid>",
  "amount": 1250.50,
  "currency": "INR",
  "status": "COMPLETED",
  "message": "Payment completed successfully",
  "createdAt": "<timestamp>"
}
```

### Refund

```json
{ "reason": "Order cancelled" }
```

`reason` is required (255 characters). Success returns `201` with the same response shape as a payment, with sender and receiver reversed.

### Review

```json
{ "decision": "APPROVED", "notes": "Verified with sender" }
```

`notes` is optional (1,000 characters). The assessment response contains `assessmentId`, `transactionId`, `riskScore`, `riskLevel`, `reasons`, `aiExplanation`, `reviewStatus`, `reviewedBy`, `reviewerEmail`, `reviewNotes`, `assessedAt` and `reviewedAt`.


| Status | Typical cause |
|---:|---|
| `400` | Invalid input, missing header, or paying your own wallet |
| `401` | Missing or invalid token, or wrong login credentials |
| `403` | Wrong role, or refunding a payment you did not receive |
| `404` | Wallet, transaction or assessment not found |
| `409` | Key reused with different data, already refunded or reviewed, duplicate email, or concurrency conflict |
| `422` | Insufficient balance |
| `429` / `503` | Rate limit exceeded / rate limiter unavailable |

Other errors use Spring's default format, and the rate limiter returns its own `error` and `message` fields.

## Tech stack

| Area | Technology |
|---|---|
| Language and framework | Java 21, Spring Boot 3.4.0 (Web, Security, Data JPA, Data Redis) |
| Data | PostgreSQL (Neon), Redis (Upstash), Flyway, HikariCP |
| Security | JJWT 0.12.6, BCrypt |
| AI | Spring AI 1.0.0, Groq, LLaMA 3.3 70B Versatile |
| API docs | Springdoc OpenAPI 2.7.0 |
| Delivery | Maven Wrapper, Docker, GitHub Actions, Amazon ECR, AWS EC2, Nginx, HTTPS |

## Running locally

**Prerequisites:** JDK 21, a PostgreSQL database, a Redis instance and a Groq API key. There is no Docker Compose file, so provision these services yourself.

> [!WARNING]
> The first Flyway migration (`V1__initial_schema.sql`) runs `DROP TABLE IF EXISTS` on `vector_store`, `transactions`, `wallets` and `users`. With `baseline-on-migrate` enabled, it also runs against an existing non-empty database that has no Flyway history. **Do not point the application at a database containing data you need.**

```bash
git clone https://github.com/YSRaahil/ClearSettle.git
cd ClearSettle
cp .env.example .env   # then fill in your own values
```

| Variable | Purpose |
|---|---|
| `NEON_HOST`, `NEON_DB`, `NEON_USER`, `NEON_PASSWORD` | Application database (connects with `sslmode=require`) |
| `UPSTASH_REDIS_URL` | Redis connection URL |
| `GROQ_API_KEY` | Groq API key |
| `JWT_SECRET` | Base64-encoded key of at least 32 bytes (`openssl rand -base64 32`) |
| `TEST_NEON_HOST`, `TEST_NEON_DB`, `TEST_NEON_USER`, `TEST_NEON_PASSWORD` | Separate test database |

Never commit `.env` or real credentials.

```bash
./mvnw spring-boot:run      # Linux/macOS
.\mvnw.cmd spring-boot:run  # Windows
```

The API starts on `http://localhost:8080`.

To try the review endpoints, promote a user directly in your local database. There is no API for this.

```sql
UPDATE users SET role = 'ROLE_COMPLIANCE_OFFICER' WHERE email = 'officer@example.com';
```

## Testing

```bash
./mvnw clean test       # Linux/macOS
.\mvnw.cmd clean test   # Windows
./mvnw clean package    # build the JAR
```

Integration tests use the `test` profile with its own database settings and need Redis. They create and delete data, so use a disposable database and Redis instance.

The suite has 73 test methods:

| Test class | Tests |
|---|---:|
| `AuthControllerTest` | 10 |
| `ComplianceReviewIntegrationTest` | 8 |
| `ComplianceScoringServiceTest` | 8 |
| `SecurityConfigTest` | 5 |
| `SecurityFilterChainIntegrationTest` | 6 |
| `JwtServiceTest` | 9 |
| `PaymentConcurrencyTest` | 4 |
| `RateLimitFilterTest` | 4 |
| `RefundServiceTest` | 10 |
| `JwtAuthFilterTest` | 9 |

Scenarios covered include:

- Ten concurrent requests with one key create exactly one payment
- Ten concurrent payments with different keys cannot overspend a wallet
- A failed payment can be retried with the same key
- Concurrent refund requests produce only one refund
- Tampered, expired and malformed JWTs are rejected
- Role restrictions on compliance endpoints
- The 16th request is rejected, and Redis unavailability returns `503`
- Risk scoring rules and one-time officer review

## Docker and deployment

The multi-stage [`Dockerfile`](Dockerfile) builds with Maven 3.9.9 on Temurin 21 and runs on a Temurin 21 JRE as a non-root user, with `-XX:MaxRAMPercentage=75.0`.

```bash
docker build -t clearsettle .
docker run --env-file .env -p 8080:8080 clearsettle
```

### GitHub Actions

- [**CI**](.github/workflows/ci.yml) runs `./mvnw clean test` on every push and pull request, with PostgreSQL and Redis service containers.
- [**Docker publish**](.github/workflows/docker-publish.yml) runs after CI succeeds on `main`, authenticates to AWS with OIDC, and pushes the image to Amazon ECR tagged `latest` and with the commit SHA.

The pipeline ends at ECR. Rolling a new image out to EC2 is a separate step.

### Deployment

The application is deployed on AWS EC2 as a Docker container behind an Nginx reverse proxy with HTTPS, at <https://16.4.9.61.sslip.io/>.
