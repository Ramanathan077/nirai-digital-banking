-- ============================================================================
-- Digital Banking System (DBS) - Transaction Service Schema
-- Database: transaction_db
-- Entity:   Transaction (@Table(name = "transactions"))
--
-- Tutorial Fidelity Notes:
--   * No SQL FOREIGN KEY to account_db.accounts (Database-per-Service isolation)
--   * sender_account_number and receiver_account_number logically reference
--     account_db.accounts(account_number) via OpenFeign & Kafka events
--   * Uses completed_at instead of updated_at per tutorial transcript [1:58:11]
--   * CHECK constraints enforce exact TransactionType and TransactionStatus enums
-- ============================================================================

USE transaction_db;

CREATE TABLE IF NOT EXISTS transactions (
    id                      VARCHAR(255)   NOT NULL,
    sender_account_number   VARCHAR(255)   NOT NULL,
    receiver_account_number VARCHAR(255)   NOT NULL,
    amount                  DECIMAL(15, 2) NOT NULL,
    type                    VARCHAR(255)   NOT NULL,
    status                  VARCHAR(255)   NOT NULL DEFAULT 'PENDING',
    description             VARCHAR(255)   NULL,
    failure_reason          VARCHAR(255)   NULL,
    reference_number        VARCHAR(255)   NULL,
    created_at              DATETIME(6)    NULL     DEFAULT CURRENT_TIMESTAMP(6),
    completed_at            DATETIME(6)    NULL,

    CONSTRAINT pk_transactions PRIMARY KEY (id),
    CONSTRAINT chk_transactions_type CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'PAYMENT', 'TRANSFER')),
    CONSTRAINT chk_transactions_status CHECK (status IN ('PENDING', 'PROCESSING', 'PENDING_VERIFICATION', 'COMPLETED', 'FAILED', 'FLAGGED')),
    INDEX idx_transactions_sender_created (sender_account_number, created_at),
    INDEX idx_transactions_receiver_created (receiver_account_number, created_at),
    INDEX idx_transactions_status_created (status, created_at)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci;
