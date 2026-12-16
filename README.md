# Nirai Digital Banking — Event-Driven FinTech Microservices & Double-Entry Ledger

**Live Sandbox:** [https://151-245-191-223.sslip.io](https://151-245-191-223.sslip.io) *(Click **Try Live Sandbox (1-Click)** to test live Spring Boot microservices, MySQL, Redis, Kafka, Razorpay Test Mode, and the Chaos Proof Lab without registration.)*

**Nirai** (*நிறை* — meaning *Equilibrium / Balance / Fullness* in Tamil) is a production-styled, event-driven banking platform built with **Java 21**, **Spring Boot 3.4**, **Spring Cloud Gateway**, **Apache Kafka (KRaft)**, **Redis**, **MySQL 8**, and **React + TypeScript (Vite)**. Rather than a single-database CRUD clone, it models the concurrency, reliability, security, and zero-drift accounting invariants required by modern payment and core-banking systems.

---

## Live Application Walkthrough

### 1. 1-Click Live Sandbox & JWT Authentication
CTOs and reviewers can jump straight into pre-funded live accounts backed by MySQL, Kafka, and Redis, register custom accounts with PBKDF2-salted JWT credentials, or preview an offline static dataset.

![Sign-in and 1-Click Live Sandbox](docs/screenshots/01-auth-sandbox.png)

### 2. Core Account Treasury & Quick-Pick Counterparty Transfers
Supports multi-account ownership (`SAVINGS`, `CURRENT`, `FIXED_DEPOSIT`), optimistic & pessimistic locking (`SELECT ... FOR UPDATE`), SHA-256 single-flight **Idempotency Keys**, daily spend caps, and seeded counterparty quick-pick chips.

![Overview Dashboard and Quick Transfers](docs/screenshots/02-overview-sandbox.png)

### 3. Live Razorpay Checkout & HMAC-SHA256 Webhook Settlement
Integrates with Razorpay Test Mode orders (`order_*`), browser checkout (**UPI `success@razorpay`**), and cryptographic `X-Razorpay-Signature` HMAC-SHA256 webhook verification to idempotently credit customer balances and emit `payment.completed` events.

![Payments and Razorpay Test Mode](docs/screenshots/03-payments-razorpay.png)

### 4. Immutable Double-Entry General Ledger & Trial Balance (`ledger-service`)
Every financial event posts a balanced journal (`SUM(DEBIT) == SUM(CREDIT)`) across customer accounts, `CLEARING:IN_TRANSIT`, and `GATEWAY:RAZORPAY_RECEIVABLE` in an isolated `ledger_db`. Repeated trial-balance reads are served in **O(1)** via an epoch-invalidated memory snapshot backed by covering indexes.

![Double-Entry Ledger and Trial Balance](docs/screenshots/04-ledger-trial-balance.png)

### 5. Automated 3-Way Cross-Database Reconciliation & Transactional Outbox
Cross-checks `payment_db` and `transaction_db` operational records in parallel against `ledger_db` using batched `IN` lookups (zero N+1 queries) with 1-click idempotent backfill/repair. Eliminates DB-vs-Kafka dual-writes using durable `outbox_events` tables, non-blocking post-commit dispatch, exponential retry backoff, and scheduled `SENT` compaction.

![3-Way Reconciliation and Transactional Outbox](docs/screenshots/05-reconciliation-outbox.png)

### 6. Live Concurrency & Chaos Proof Lab
Run live concurrency and fault-injection experiments directly from the UI against the production container stack:
- **Double-Spend Race Attack**: Barrier-synchronized (`CountDownLatch`) simultaneous 70%-balance transfers proving mutual exclusion under MySQL `FOR UPDATE` (`accepted <= 1`, zero overdraft, `Drift = ₹0.00`).
- **Idempotency Key Storm**: Concurrent duplicate transfer requests sharing one `Idempotency-Key` proving exactly-once execution (`HTTP 201` once + `HTTP 409 Conflict` deduplication, `Drift = ₹0.00`).
- **Outbox Fault Recovery**: Injects a simulated broker failure (`attempts=1`) into `outbox_events` and proves automatic scheduled relay recovery to `SENT`.

![Live Concurrency and Chaos Proof Lab](docs/screenshots/06-proof-lab.png)

---

## System Architecture

```mermaid
flowchart LR
    User["Browser / Client"] --> Caddy["Caddy TLS (:443)"]
    Caddy --> UI["Nginx + React SPA (:80)"]
    UI -->|/api/**| GW["API Gateway (:8080)<br/>JWT Auth + Redis Rate Limit + Internal Block"]

    GW -->|/api/v1/auth, /accounts| AS["account-service (:8081)"]
    GW -->|/api/v1/transactions| TS["transaction-service (:8082)<br/>Transactional Outbox"]
    GW -->|/api/v1/payments| PS["payment-service (:8083)<br/>Razorpay + Outbox"]
    GW -->|/api/v1/notifications| NS["notification-service (:8085)"]
    GW -->|/api/v1/ledger| LS["ledger-service (:8086)<br/>Double-Entry + Recon + Proof Lab"]

    AS <--> ADB[("account_db (MySQL)")]
    TS <--> TDB[("transaction_db (MySQL)")]
    PS <--> PDB[("payment_db (MySQL)")]
    LS <--> LDB[("ledger_db (MySQL)")]

    TS <--> Redis[("Redis (:6379)")]
    GW --> Redis
    FD["fraud-detection-service (:8084)"] --> Redis

    TS -->|Outbox Relay| Kafka["Apache Kafka KRaft (:29092)"]
    PS -->|Outbox Relay| Kafka
    Kafka --> AS
    Kafka --> FD
    Kafka --> NS
    Kafka --> LS
```

---

## Services & Responsibilities

| Service | Port | Database / Store | Core Responsibilities |
| :--- | :--- | :--- | :--- |
| **`api-gateway`** | `8080` | Redis | HMAC-SHA256 JWT validation, `X-Auth-Subject`/`X-Auth-Role` injection, Redis rate limiting, and `403` blocking of `/internal/`, `/deduct`, `/credit` routes |
| **`account-service`** | `8081` | `account_db` | PBKDF2 auth, multi-type accounts, `PESSIMISTIC_WRITE` debit locking, Kafka Saga credit/compensation consumer, 1-Click Demo Sandbox seeding |
| **`transaction-service`** | `8082` | `transaction_db`, Redis | Synchronous hold debit, SHA-256 atomic idempotency, 6-digit Redis OTP verification, `outbox_events` relay & periodic compaction |
| **`payment-service`** | `8083` | `payment_db` | Razorpay order creation, constant-time HMAC-SHA256 webhook signature verification, idempotent settlement, `outbox_events` relay |
| **`fraud-detection-service`** | `8084` | Redis | Asynchronous Kafka risk evaluation, velocity/threshold step-up OTP triggers, automatic failure compensation orchestration |
| **`notification-service`** | `8085` | In-Memory / Log | Real-time Kafka consumer for OTP & settlement alerts with owner/admin IDOR enforcement |
| **`ledger-service`** | `8086` | `ledger_db` | Balanced double-entry postings, O(1) cached trial balance, batched parallel 3-way reconciliation/repair, live Concurrency & Chaos Proof Lab |
| **`frontend`** | `3000` | Static / Nginx | React 19 + TypeScript SPA with lazy-loaded tabs, windowing, live Ledger/Proof Lab, and Razorpay Checkout integration |

---

## Engineering & Security Highlights

- **Strict Financial Invariants**: `LedgerService` rejects any imbalanced journal (`DEBIT != CREDIT`) before persistence and routes asynchronous Saga transfers through `CLEARING:IN_TRANSIT` (`TRANSFER_HOLD` -> `TRANSFER_SETTLED` or `TRANSFER_REVERSAL`).
- **Gateway & Service-Level IDOR Defense**: External requests to internal settlement/summary paths (`/api/v1/accounts/*/deduct`, `/api/v1/accounts/*/credit`, `/api/v1/**/internal/**`) are rejected with `403 Forbidden` at the gateway. `AccountController`, `TransactionController`, `PaymentController`, `NotificationController`, and `LedgerController` all verify account ownership against `X-Auth-Subject`.
- **Resource Optimization (Runs Live on 1 vCPU / 4 GB VPS)**: All 12 production containers (including MySQL 8.4, native KRaft Kafka, Redis, Caddy, Nginx, and 7 Spring Boot JVMs) operate comfortably under 2.4 GiB total RSS using `UseSerialGC`, heap shrinking (`MinHeapFreeRatio=10`, `MaxHeapFreeRatio=25`), single SQL `JOIN` projections, and parallel HTTP calls.

---

## Verified Test Coverage

- **Backend Unit Tests (`.\mvnw.cmd test -B`)**: **37 tests passing across all 7 Java modules (0 failures, 0 skipped)**:
  - `account-service` (10), `api-gateway` (4), `transaction-service` (7), `payment-service` (5), `fraud-detection-service` (3), `notification-service` (4), `ledger-service` (4)
- **Live End-to-End Integration (`.\scripts\e2e-test.ps1`)**:
  - Verified against live `https://151-245-191-223.sslip.io` covering health/CORS, JWT auth, account creation, Razorpay order generation, clean transfer + idempotency, fraud OTP step-up, wrong-OTP block/refund + admin unblock, `403` internal/IDOR blocking, 1-click sandbox login, trial balance zero-drift, 3-way reconciliation repair, transactional outbox delivery, Idempotency Storm, Double-Spend Race, and Outbox Fault Recovery.

---

## Running Locally

### Prerequisites
- Docker & Docker Compose
- Java 21 & Node.js 20+ (only needed for local builds/tests)
- MySQL 8+ on `localhost:3306` (for default `docker-compose.yml`), or use `docker-compose.cloud.yml` for containerized MySQL

### 1. Configure Environment
```bash
cp .env.example .env
# Edit .env with your DB password and a 32+ char BANKING_AUTH_JWT_SECRET
```

### 2. Build & Launch Full Stack
**macOS / Linux:**
```bash
mvn package -DskipTests -B
cd frontend && npm ci && npm run build && cd ..
docker compose up -d --build
```
**Windows PowerShell:**
```powershell
.\mvnw.cmd package -DskipTests -B
cd frontend; npm ci; npm run build; cd ..
docker compose up -d --build
```
- **Web UI**: `http://localhost:3000`
- **API Gateway**: `http://localhost:8080`

### 3. Run Unit & End-to-End Tests
```bash
mvn test -B   # Windows: .\mvnw.cmd test -B
```
```powershell
.\scripts\e2e-test.ps1
```

*(See [HOSTING.md](HOSTING.md) for single-VPS HTTPS deployment details via Caddy + `docker-compose.cloud.yml`.)*
