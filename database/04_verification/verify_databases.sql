-- ============================================================================
-- Digital Banking System (DBS) - Database Verification Script
-- Verifies databases, tables, columns, data types, constraints, indexes,
-- absence of cross-DB foreign keys, and basic SELECT queries.
-- ============================================================================

-- 1. Verify all 3 required databases exist
SELECT SCHEMA_NAME AS database_name,
       DEFAULT_CHARACTER_SET_NAME AS charset_name,
       DEFAULT_COLLATION_NAME AS collation_name
FROM INFORMATION_SCHEMA.SCHEMATA
WHERE SCHEMA_NAME IN ('account_db', 'transaction_db', 'payment_db')
ORDER BY FIELD(SCHEMA_NAME, 'account_db', 'transaction_db', 'payment_db');

-- 2. Verify all expected tables exist
SELECT TABLE_SCHEMA AS database_name,
       TABLE_NAME AS table_name,
       ENGINE AS storage_engine,
       TABLE_COLLATION AS table_collation
FROM INFORMATION_SCHEMA.TABLES
WHERE TABLE_SCHEMA IN ('account_db', 'transaction_db', 'payment_db')
ORDER BY FIELD(TABLE_SCHEMA, 'account_db', 'transaction_db', 'payment_db'), TABLE_NAME;

-- 3. Inspect columns, data types, nullability, and defaults
SELECT TABLE_SCHEMA AS database_name,
       TABLE_NAME AS table_name,
       ORDINAL_POSITION AS pos,
       COLUMN_NAME AS column_name,
       COLUMN_TYPE AS column_type,
       IS_NULLABLE AS is_nullable,
       COLUMN_DEFAULT AS column_default,
       COLUMN_KEY AS column_key,
       EXTRA AS extra_info
FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA IN ('account_db', 'transaction_db', 'payment_db')
ORDER BY FIELD(TABLE_SCHEMA, 'account_db', 'transaction_db', 'payment_db'), TABLE_NAME, ORDINAL_POSITION;

-- 4. Verify Primary Keys, Unique Constraints, Foreign Keys, and Check Constraints
SELECT tc.TABLE_SCHEMA AS database_name,
       tc.TABLE_NAME AS table_name,
       tc.CONSTRAINT_NAME AS constraint_name,
       tc.CONSTRAINT_TYPE AS constraint_type,
       GROUP_CONCAT(kcu.COLUMN_NAME ORDER BY kcu.ORDINAL_POSITION) AS columns_involved
FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
LEFT JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu
  ON tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA
 AND tc.TABLE_NAME = kcu.TABLE_NAME
 AND tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME
WHERE tc.TABLE_SCHEMA IN ('account_db', 'transaction_db', 'payment_db')
GROUP BY tc.TABLE_SCHEMA, tc.TABLE_NAME, tc.CONSTRAINT_NAME, tc.CONSTRAINT_TYPE
ORDER BY FIELD(tc.TABLE_SCHEMA, 'account_db', 'transaction_db', 'payment_db'), tc.TABLE_NAME, tc.CONSTRAINT_TYPE, tc.CONSTRAINT_NAME;

-- 5. Inspect CHECK constraint expressions
SELECT cc.CONSTRAINT_SCHEMA AS database_name,
       tc.TABLE_NAME AS table_name,
       cc.CONSTRAINT_NAME AS constraint_name,
       cc.CHECK_CLAUSE AS check_clause
FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc
JOIN INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
WHERE cc.CONSTRAINT_SCHEMA IN ('account_db', 'transaction_db', 'payment_db')
ORDER BY FIELD(cc.CONSTRAINT_SCHEMA, 'account_db', 'transaction_db', 'payment_db'), tc.TABLE_NAME, cc.CONSTRAINT_NAME;

-- 6. Inspect indexes
SELECT TABLE_SCHEMA AS database_name,
       TABLE_NAME AS table_name,
       INDEX_NAME AS index_name,
       NON_UNIQUE AS non_unique,
       SEQ_IN_INDEX AS seq,
       COLUMN_NAME AS column_name
FROM INFORMATION_SCHEMA.STATISTICS
WHERE TABLE_SCHEMA IN ('account_db', 'transaction_db', 'payment_db')
ORDER BY FIELD(TABLE_SCHEMA, 'account_db', 'transaction_db', 'payment_db'), TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX;

-- 7. Basic SELECT structure verification queries
SELECT COUNT(*) AS accounts_row_count FROM account_db.accounts;
SELECT * FROM account_db.accounts LIMIT 5;

SELECT COUNT(*) AS transactions_row_count FROM transaction_db.transactions;
SELECT * FROM transaction_db.transactions LIMIT 5;

SELECT COUNT(*) AS payments_row_count FROM payment_db.payments;
SELECT * FROM payment_db.payments LIMIT 5;
