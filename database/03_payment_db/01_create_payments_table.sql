-- ============================================================================
-- Digital Banking System (DBS) - Payment Service Schema
-- Database: payment_db (inferred consistent with account_db & transaction_db)
-- Entity:   Payment (@Table(name = "payments"))
--
-- Tutorial Fidelity Notes:
--   * No SQL FOREIGN KEY to account_db.accounts (Database-per-Service isolation)
--   * account_number logically associates payments with account_db.accounts
--   * razorpay_order_id and razorpay_payment_id store Razorpay gateway identifiers
--   * CHECK constraint enforces exact PaymentStatus enum values
-- ============================================================================

USE payment_db;

CREATE TABLE IF NOT EXISTS payments (
    id                  VARCHAR(255)   NOT NULL,
    razorpay_order_id   VARCHAR(255)   NULL,
    razorpay_payment_id VARCHAR(255)   NULL,
    account_number      VARCHAR(255)   NOT NULL,
    amount              DECIMAL(15, 2) NOT NULL,
    currency            VARCHAR(255)   NULL,
    status              VARCHAR(255)   NOT NULL DEFAULT 'CREATED',
    description         VARCHAR(255)   NULL,
    failure_reason      VARCHAR(255)   NULL,
    created_at          DATETIME(6)    NULL     DEFAULT CURRENT_TIMESTAMP(6),
    updated_at          DATETIME(6)    NULL     DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),

    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT uk_payments_razorpay_order_id UNIQUE (razorpay_order_id),
    CONSTRAINT chk_payments_status CHECK (status IN ('CREATED', 'PENDING', 'COMPLETED', 'FAILED', 'REFUNDED')),
    INDEX idx_payments_account_number (account_number)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci;
