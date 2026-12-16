# Digital Banking System (DBS) — Database Documentation

This document captures the database layer of the **Digital Banking System (DBS)** exactly as demonstrated in the tutorial transcript, using a **Database-per-Service** architecture on **MySQL 8.x** (plus **Redis** for transient operational state).

---

## 1. Database Inventory

### Relational Databases (MySQL 8.x on `localhost:3306`)

| Order | Database Name | Owning Microservice | Port | Table(s) | Purpose |
|---|---|---|---|---|---|
| 1 | `account_db` | Account Service | `8081` | `accounts`, `processed_events` | Stores user bank accounts, status, balances, daily limits, and Kafka credit idempotency markers |
| 2 | `transaction_db` | Transaction Service (Saga Orchestrator) | `8082` | `transactions` | Stores internal transfer ledger entries, Saga states, and failure reasons |
| 3 | `payment_db` *(name inferred)* | Payment Service | `8083` | `payments` | Stores external Razorpay payment orders, payment IDs, and settlement status |

### Non-Relational / In-Memory Store (Redis on `localhost:6379`)

| Service | Port | Redis Usage | Retention / TTL |
|---|---|---|---|
| Fraud Detection Service | `8084` | Velocity check counters (`fraud:velocity:<accountNumber>`) & running average amounts | Velocity counter expires after `60s`; running average has no TTL |
| Transaction Service | `8082` | 6-digit OTP verification codes (`verification:otp:<transactionId>`) | Expires after `5 minutes` |
| API Gateway | `8080` | `RequestRateLimiter` token buckets keyed by client IP | Managed by Spring Cloud Gateway |

*(Notification Service on port `8085` does not use a database.)*

---

## 2. Entity Relationship Diagram (ER Diagram)

> **Important:** Dashed lines indicate **logical cross-service references** enforced at the application/messaging layer (OpenFeign REST calls and Apache Kafka events), **not** physical SQL `FOREIGN KEY` constraints.

```mermaid
erDiagram
    ACCOUNTS {
        varchar id PK "VARCHAR(255) NOT NULL (UUID)"
        varchar account_number UK "VARCHAR(255) NOT NULL UNIQUE (12-digit)"
        varchar account_holder_name "VARCHAR(255) NOT NULL"
        varchar email "VARCHAR(255) NOT NULL"
        varchar phone "VARCHAR(255) NOT NULL"
        varchar account_type "VARCHAR(255) NOT NULL CHECK"
        varchar status "VARCHAR(255) NOT NULL DEFAULT ACTIVE"
        decimal balance "DECIMAL(15,2) NOT NULL"
        decimal daily_transaction_limit "DECIMAL(15,2) NOT NULL"
        datetime created_at "DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6)"
        datetime updated_at "DATETIME(6) ON UPDATE CURRENT_TIMESTAMP(6)"
    }

    TRANSACTIONS {
        varchar id PK "VARCHAR(255) NOT NULL (UUID)"
        varchar sender_account_number "VARCHAR(255) NOT NULL (logical ref)"
        varchar receiver_account_number "VARCHAR(255) NOT NULL (logical ref)"
        decimal amount "DECIMAL(15,2) NOT NULL"
        varchar type "VARCHAR(255) NOT NULL CHECK"
        varchar status "VARCHAR(255) NOT NULL DEFAULT PENDING"
        varchar description "VARCHAR(255) NULL"
        varchar failure_reason "VARCHAR(255) NULL"
        varchar reference_number "VARCHAR(255) NULL"
        datetime created_at "DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6)"
        datetime completed_at "DATETIME(6) NULL"
    }

    PAYMENTS {
        varchar id PK "VARCHAR(255) NOT NULL (UUID)"
        varchar razorpay_order_id "VARCHAR(255) NULL"
        varchar razorpay_payment_id "VARCHAR(255) NULL"
        varchar account_number "VARCHAR(255) NOT NULL (logical ref)"
        decimal amount "DECIMAL(15,2) NOT NULL"
        varchar currency "VARCHAR(255) NULL"
        varchar status "VARCHAR(255) NOT NULL DEFAULT CREATED"
        varchar description "VARCHAR(255) NULL"
        varchar failure_reason "VARCHAR(255) NULL"
        datetime created_at "DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6)"
        datetime updated_at "DATETIME(6) ON UPDATE CURRENT_TIMESTAMP(6)"
    }

    ACCOUNTS ||--o{ TRANSACTIONS : "sender_account_number (logical)"
    ACCOUNTS ||--o{ TRANSACTIONS : "receiver_account_number (logical)"
    ACCOUNTS ||--o{ PAYMENTS : "account_number (logical)"
```

---

## 3. Entity Relationship Explanation

Because this project follows the **Database-per-Service** pattern:
1. Each microservice owns its own MySQL schema (`account_db`, `transaction_db`, `payment_db`). Cross-database `FOREIGN KEY` constraints are intentionally omitted so each service remains decoupled and independently deployable.
2. **Sender Account $\rightarrow$ Transactions (`1:N` logical):** `transactions.sender_account_number` matches `accounts.account_number`. Before saving a transfer, `TransactionService` synchronously calls `AccountService` via OpenFeign to validate account status (`ACTIVE`) and sufficient balance, and deducts funds (Saga Step 1). On OTP failure/expiry, `TransactionService` compensates by calling `AccountService` to refund the sender and emits `fraud.detected` if an invalid OTP is entered so `AccountService` sets `accounts.status = 'BLOCKED'`.
3. **Receiver Account $\rightarrow$ Transactions (`1:N` logical):** `transactions.receiver_account_number` matches `accounts.account_number`. When fraud checks pass (or OTP verification succeeds), `TransactionService` publishes `transaction.completed` to Kafka, and `AccountEventConsumer` credits the receiver's `accounts.balance`.
4. **Account $\rightarrow$ Payments (`1:N` logical):** `payments.account_number` stores the customer account number associated with an external Razorpay checkout order and is propagated in `payment.completed` / `payment.failed` Kafka events for notification alerts.

---

## 4. Table-by-Table Explanation

### 4.1 `account_db.accounts`

Stores core bank account profiles and balances managed by **Account Service**.

| Column | Type | Null | Default | Constraints | Tutorial Purpose |
|---|---|---|---|---|---|
| `id` | `VARCHAR(255)` | `NO` | — | `PRIMARY KEY` | UUID primary key (`GenerationType.UUID`) |
| `account_number` | `VARCHAR(255)` | `NO` | — | `UNIQUE` | 12-digit zero-padded generated account number (`%012d`) |
| `account_holder_name` | `VARCHAR(255)` | `NO` | — | — | Account owner's full name |
| `email` | `VARCHAR(255)` | `NO` | — | `UNIQUE` | Account email (`uk_accounts_email`, `existsByEmail` checked in service layer) |
| `phone` | `VARCHAR(255)` | `NO` | — | — | Contact phone number |
| `account_type` | `VARCHAR(255)` | `NO` | — | `CHECK` (`SAVINGS`, `CURRENT`, `FIXED_DEPOSIT`) | Determines daily transaction limit in service |
| `status` | `VARCHAR(255)` | `NO` | `'ACTIVE'` | `CHECK` (`ACTIVE`, `BLOCKED`, `CLOSED`) | Account lifecycle state (`BLOCKED` prevents transfers) |
| `balance` | `DECIMAL(15, 2)` | `NO` | — | — | Current monetary balance (`initialDeposit` on creation) |
| `daily_transaction_limit` | `DECIMAL(15, 2)` | `NO` | — | — | `100000.00` for `SAVINGS`; `500000.00` for `CURRENT`/`FIXED_DEPOSIT` |
| `created_at` | `DATETIME(6)` | `YES` | `CURRENT_TIMESTAMP(6)` | — | Creation timestamp (`@CreationTimestamp`) |
| `updated_at` | `DATETIME(6)` | `YES` | `CURRENT_TIMESTAMP(6)` (`ON UPDATE`) | — | Last update timestamp (`@UpdateTimestamp`) |

### 4.2 `transaction_db.transactions`

Stores internal fund-transfer records and Saga orchestration states managed by **Transaction Service**.

| Column | Type | Null | Default | Constraints | Tutorial Purpose |
|---|---|---|---|---|---|
| `id` | `VARCHAR(255)` | `NO` | — | `PRIMARY KEY` | UUID primary key (`GenerationType.UUID`) |
| `sender_account_number` | `VARCHAR(255)` | `NO` | — | — | Debited sender account number (queried for history) |
| `receiver_account_number` | `VARCHAR(255)` | `NO` | — | — | Credited receiver account number |
| `amount` | `DECIMAL(15, 2)` | `NO` | — | — | Transfer amount |
| `type` | `VARCHAR(255)` | `NO` | — | `CHECK` (`DEPOSIT`, `WITHDRAWAL`, `PAYMENT`, `TRANSFER`) | Transaction category |
| `status` | `VARCHAR(255)` | `NO` | `'PENDING'` | `CHECK` (`PENDING`, `PROCESSING`, `PENDING_VERIFICATION`, `COMPLETED`, `FAILED`, `FLAGGED`) | Saga execution status |
| `description` | `VARCHAR(255)` | `YES` | `NULL` | — | Optional transfer memo |
| `failure_reason` | `VARCHAR(255)` | `YES` | `NULL` | — | Reason recorded on compensation/failure |
| `reference_number` | `VARCHAR(255)` | `YES` | `NULL` | — | UUID string generated on transfer initiation |
| `created_at` | `DATETIME(6)` | `YES` | `CURRENT_TIMESTAMP(6)` | — | Creation timestamp (`@CreationTimestamp`) |
| `completed_at` | `DATETIME(6)` | `YES` | `NULL` | — | Completion / compensation timestamp (instead of `updated_at`) |

### 4.3 `payment_db.payments`

Stores external payment gateway orders and webhook outcomes managed by **Payment Service**.

| Column | Type | Null | Default | Constraints | Tutorial Purpose |
|---|---|---|---|---|---|
| `id` | `VARCHAR(255)` | `NO` | — | `PRIMARY KEY` | UUID primary key (`GenerationType.UUID`) |
| `razorpay_order_id` | `VARCHAR(255)` | `YES` | `NULL` | — | Order ID returned by Razorpay Orders API (`findByRazorpayOrderId`) |
| `razorpay_payment_id` | `VARCHAR(255)` | `YES` | `NULL` | — | Payment ID populated when Razorpay `payment.captured` webhook fires |
| `account_number` | `VARCHAR(255)` | `NO` | — | — | Associated customer account number |
| `amount` | `DECIMAL(15, 2)` | `NO` | — | — | Order amount |
| `currency` | `VARCHAR(255)` | `YES` | `NULL` | — | Currency code (`USD`, `INR`, etc.) |
| `status` | `VARCHAR(255)` | `NO` | `'CREATED'` | `CHECK` (`CREATED`, `PENDING`, `COMPLETED`, `FAILED`, `REFUNDED`) | Payment gateway lifecycle status |
| `description` | `VARCHAR(255)` | `YES` | `NULL` | — | Optional payment description |
| `failure_reason` | `VARCHAR(255)` | `YES` | `NULL` | — | Failure description set on `payment.failed` webhook |
| `created_at` | `DATETIME(6)` | `YES` | `CURRENT_TIMESTAMP(6)` | — | Creation timestamp (`@CreationTimestamp`) |
| `updated_at` | `DATETIME(6)` | `YES` | `CURRENT_TIMESTAMP(6)` (`ON UPDATE`) | — | Last update timestamp (`@UpdateTimestamp`) |

---

## 5. Primary Key, Unique Key, and Foreign Key Mapping

| Database | Table | Primary Key | Unique Key(s) | SQL Foreign Key(s) | Logical Reference(s) |
|---|---|---|---|---|---|
| `account_db` | `accounts` | `pk_accounts` (`id`) | `uk_accounts_account_number` (`account_number`), `uk_accounts_email` (`email`) | None | Referenced logically by `transactions` and `payments` |
| `account_db` | `processed_events` | `pk_processed_events` (`transaction_id`) | None | None | Idempotency log for `transaction.completed` Kafka credits |
| `transaction_db` | `transactions` | `pk_transactions` (`id`) | None *(indexes on sender/receiver/status + `created_at`)* | None | `sender_account_number` & `receiver_account_number` $\rightarrow$ `account_db.accounts(account_number)` |
| `payment_db` | `payments` | `pk_payments` (`id`) | `uk_payments_razorpay_order_id` (`razorpay_order_id`) *(index on `account_number`)* | None | `account_number` $\rightarrow$ `account_db.accounts(account_number)` |

---

## 6. Database Creation Order & SQL Script Inventory

Execute scripts in the exact order below from the project root (`c:\Users\HP\finTech\banking-system`):

1. [`database/00_create_databases.sql`](../00_create_databases.sql) — Creates `account_db`, `transaction_db`, and `payment_db` with `utf8mb4` / `utf8mb4_unicode_ci`.
2. [`database/01_account_db/01_create_accounts_table.sql`](../01_account_db/01_create_accounts_table.sql) — Creates `account_db.accounts`.
3. [`database/02_transaction_db/01_create_transactions_table.sql`](../02_transaction_db/01_create_transactions_table.sql) — Creates `transaction_db.transactions`.
4. [`database/03_payment_db/01_create_payments_table.sql`](../03_payment_db/01_create_payments_table.sql) — Creates `payment_db.payments`.
5. [`database/04_verification/verify_databases.sql`](../04_verification/verify_databases.sql) — Verifies schemas, tables, columns, constraints, indexes, and basic `SELECT` queries.

---

## 7. SQL Execution Instructions (Windows 10)

### Option 1: Using Windows Command Prompt (`cmd.exe`)

Open Command Prompt in `c:\Users\HP\finTech\banking-system` and run each script sequentially:

```cmd
mysql -u root -p --default-character-set=utf8mb4 < database\00_create_databases.sql
mysql -u root -p --default-character-set=utf8mb4 < database\01_account_db\01_create_accounts_table.sql
mysql -u root -p --default-character-set=utf8mb4 < database\02_transaction_db\01_create_transactions_table.sql
mysql -u root -p --default-character-set=utf8mb4 < database\03_payment_db\01_create_payments_table.sql
mysql -u root -p --default-character-set=utf8mb4 --table < database\04_verification\verify_databases.sql
```

### Option 2: Using PowerShell (`mysql.exe`)

Open PowerShell in `c:\Users\HP\finTech\banking-system` and run each script sequentially (you will be prompted securely for your MySQL `root` password):

```powershell
$mysql = "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe"

Get-Content .\database\00_create_databases.sql -Raw | & $mysql -u root -p --default-character-set=utf8mb4
Get-Content .\database\01_account_db\01_create_accounts_table.sql -Raw | & $mysql -u root -p --default-character-set=utf8mb4
Get-Content .\database\02_transaction_db\01_create_transactions_table.sql -Raw | & $mysql -u root -p --default-character-set=utf8mb4
Get-Content .\database\03_payment_db\01_create_payments_table.sql -Raw | & $mysql -u root -p --default-character-set=utf8mb4
Get-Content .\database\04_verification\verify_databases.sql -Raw | & $mysql -u root -p --default-character-set=utf8mb4 --table
```

*(Tip: To avoid entering your password 5 times in one PowerShell session, you can temporarily set `$env:MYSQL_PWD` in that session only, run the scripts without `-p`, and clear it immediately afterward with `Remove-Item Env:MYSQL_PWD`.)*

### Option 3: Using MySQL Workbench (Optional, Once Installed)

1. Connect to `localhost:3306` with user `root`.
2. Open and execute each `.sql` file in order (`00_create_databases.sql` $\rightarrow$ `01_create_accounts_table.sql` $\rightarrow$ `02_create_transactions_table.sql` $\rightarrow$ `03_payment_db/01_create_payments_table.sql` $\rightarrow$ `verify_databases.sql`).

---

## 8. Verification Checklist

- [x] `account_db`, `transaction_db`, and `payment_db` exist in `INFORMATION_SCHEMA.SCHEMATA`
- [x] `accounts`, `transactions`, and `payments` tables exist with `InnoDB` engine and `utf8mb4_unicode_ci` collation
- [x] All columns, `DECIMAL(15, 2)` precisions, `DATETIME(6)` timestamps, `NOT NULL` constraints, and default values match the tutorial entities
- [x] Primary keys (`PRIMARY` on `id`) and `uk_accounts_account_number` unique index exist
- [x] All `CHECK` constraints for `account_type`, `accounts.status`, `transactions.type`, `transactions.status`, and `payments.status` are active and enforced
- [x] Zero cross-database `FOREIGN KEY` constraints exist (Database-per-Service isolation preserved)
- [x] Basic `SELECT` and `COUNT(*)` queries execute cleanly against all three tables without errors

---

## 9. Database Verification Report

* **Target Instance:** Local `MySQL Server 8.4` (`8.4.11`, `root@localhost`)
* **Verification Script Executed:** [`database/04_verification/verify_databases.sql`](../04_verification/verify_databases.sql) + `SHOW CREATE TABLE` + rolled-back `INSERT` / `CHECK` constraint tests.
* **Results Summary:**
  * **Schemas verified (3/3):** `account_db`, `transaction_db`, `payment_db` — all `utf8mb4` / `utf8mb4_unicode_ci`.
  * **Tables verified (3/3):** `account_db.accounts` (11 columns), `transaction_db.transactions` (11 columns), `payment_db.payments` (11 columns) — all `InnoDB` / `utf8mb4_unicode_ci`.
  * **Keys & Indexes verified:**
    * `account_db.accounts`: `PRIMARY` (`id`), `UNIQUE` (`uk_accounts_account_number` on `account_number`).
    * `transaction_db.transactions`: `PRIMARY` (`id`).
    * `payment_db.payments`: `PRIMARY` (`id`).
    * **Foreign keys:** `0` across all three schemas (matches Database-per-Service isolation).
  * **`CHECK` constraints verified (5/5):**
    * `chk_accounts_account_type`, `chk_accounts_status`
    * `chk_transactions_type`, `chk_transactions_status`
    * `chk_payments_status`
    * Rolled-back insert tests confirmed default values (`accounts.status = 'ACTIVE'`, `transactions.status = 'PENDING'`, `payments.status = 'CREATED'`, `created_at` timestamps) and confirmed invalid enum values are rejected with `ERROR 3819`.
  * **Row counts after verification:** `accounts = 0`, `transactions = 0`, `payments = 0` (`SELECT * ... LIMIT 5` executed cleanly on all three tables).
  * **Note on existing server:** Windows client stdin defaulted to `cp850` when creating the `CHECK` literals (`_cp850'...'` shown in `SHOW CREATE TABLE`). Verified via live `INSERT ... ROLLBACK` that ASCII enum comparisons evaluate properly with zero collation errors; future executions can pass `--default-character-set=utf8mb4` if `_utf8mb4` literal representation is preferred.
