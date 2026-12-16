# Nirai Digital Banking UI

Lightweight, Wise-inspired React + TypeScript frontend for the **Digital Banking System**.

## Architecture

- **Framework**: React 19 + TypeScript + Vite (zero CSS/UI framework or state library dependencies)
- **Icons & Typography**: `lucide-react` (tree-shaken) and `@fontsource/inter` (Latin subsets only, with `tabular-nums`)
- **Code Splitting**: Lazy-loaded routes (`Overview`, `Accounts`, `Transactions`, `Payments`, `Ledger & Lab`, `Settings`) via `React.lazy` and `Suspense`
- **Data Separation**:
  - `src/types/banking.ts`: Exact interfaces matching `account_db.accounts`, `transaction_db.transactions`, and `payment_db.payments`
  - `src/data/mockBankingData.ts`: Isolated demonstration dataset (default mode)
  - `src/services/apiClient.ts` & `src/services/bankingRepository.ts`: Repository layer connecting to the Spring Cloud API Gateway (`http://localhost:8080/api/v1`) through Vite's same-origin `/api` proxy (`vite.config.ts`).

## Commands

```bash
npm install
npm run dev
npm run build
npm run preview
```

## Connecting to the Live Backend

1. Ensure MySQL (`3306`), Redis (`6379`), Kafka (`9092`), and the Spring Boot microservices (`api-gateway` on `8080`, `account-service` on `8081`, `transaction-service` on `8082`, `payment-service` on `8083`, `fraud-detection-service` on `8084`, `notification-service` on `8085`, `ledger-service` on `8086`) are running.
2. Open **Settings → Data Source & Live Backend**, enter one or more 12-digit account numbers created via `POST /api/v1/accounts`, and click **Load Live API**.
