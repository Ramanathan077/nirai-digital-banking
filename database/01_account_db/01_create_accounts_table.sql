-- ============================================================================
-- Digital Banking System (DBS) - Account Service Schema
-- Database: account_db
-- Entity:   Account (@Table(name = "accounts"))
--
-- Tutorial Fidelity Notes:
--   * id maps @Id @GeneratedValue(strategy = GenerationType.UUID) on String -> VARCHAR(255)
--   * String and @Enumerated(EnumType.STRING) fields default to VARCHAR(255)
--   * account_number has UNIQUE constraint (@Column(nullable = false, unique = true))
--   * balance and daily_transaction_limit use DECIMAL(15, 2) (scale 2 aligned with
--     Transaction and Payment entities; precision 15 specified in Account entity)
--   * CHECK constraints enforce exact AccountType and AccountStatus enum values
-- ============================================================================

USE account_db;

CREATE TABLE IF NOT EXISTS accounts (
    id                      VARCHAR(255)   NOT NULL,
    account_number          VARCHAR(255)   NOT NULL,
    account_holder_name     VARCHAR(255)   NOT NULL,
    email                   VARCHAR(255)   NOT NULL,
    phone                   VARCHAR(255)   NOT NULL,
    account_type            VARCHAR(255)   NOT NULL,
    status                  VARCHAR(255)   NOT NULL DEFAULT 'ACTIVE',
    balance                 DECIMAL(15, 2) NOT NULL,
    daily_transaction_limit DECIMAL(15, 2) NOT NULL,
    created_at              DATETIME(6)    NULL     DEFAULT CURRENT_TIMESTAMP(6),
    updated_at              DATETIME(6)    NULL     DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),

    CONSTRAINT pk_accounts PRIMARY KEY (id),
    CONSTRAINT uk_accounts_account_number UNIQUE (account_number),
    CONSTRAINT uk_accounts_email_type UNIQUE (email, account_type),
    CONSTRAINT chk_accounts_account_type CHECK (account_type IN ('SAVINGS', 'CURRENT', 'FIXED_DEPOSIT')),
    CONSTRAINT chk_accounts_status CHECK (status IN ('ACTIVE', 'BLOCKED', 'CLOSED'))
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS processed_events (
    transaction_id VARCHAR(255) NOT NULL,
    processed_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),

    CONSTRAINT pk_processed_events PRIMARY KEY (transaction_id)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bank_users (
    email           VARCHAR(254) NOT NULL,
    password_hash   VARCHAR(512) NOT NULL,
    role            VARCHAR(16)  NOT NULL DEFAULT 'CUSTOMER',
    otp_hash        VARCHAR(128) NULL,
    otp_expires_at  DATETIME(6)  NULL,
    failed_attempts INT          NOT NULL DEFAULT 0,
    locked_until    DATETIME(6)  NULL,

    CONSTRAINT pk_bank_users PRIMARY KEY (email)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci;
