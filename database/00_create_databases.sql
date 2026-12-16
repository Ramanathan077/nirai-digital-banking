-- ============================================================================
-- Digital Banking System (DBS) - Database Creation Script
-- Source: Tutorial Transcript (Database-per-Service Microservices Architecture)
-- Target DBMS: MySQL 8.x (tested for MySQL 8.0 / 8.4)
--
-- Creation Order:
--   1. account_db     (Account Service - port 8081)
--   2. transaction_db (Transaction Service - port 8082)
--   3. payment_db     (Payment Service - port 8083)
--   4. ledger_db      (Ledger Service - port 8086)
--
-- Note: Fraud Detection Service (8084), Notification Service (8085), and
-- API Gateway (8080) do not use MySQL databases.
-- ============================================================================

CREATE DATABASE IF NOT EXISTS account_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE DATABASE IF NOT EXISTS transaction_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE DATABASE IF NOT EXISTS payment_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE DATABASE IF NOT EXISTS ledger_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;
