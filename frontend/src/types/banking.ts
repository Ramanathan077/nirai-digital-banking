// Exact TypeScript domain types aligned with account_db, transaction_db, and payment_db

export type AccountType = 'SAVINGS' | 'CURRENT' | 'FIXED_DEPOSIT';
export type AccountStatus = 'ACTIVE' | 'BLOCKED' | 'CLOSED';

export interface BankAccount {
  id: string;
  accountNumber: string;
  accountHolderName: string;
  email: string;
  phone: string;
  accountType: AccountType;
  status: AccountStatus;
  balance: number;
  dailyTransactionLimit: number;
  createdAt: string;
  updatedAt: string;
}

export type TransactionType = 'DEPOSIT' | 'WITHDRAWAL' | 'PAYMENT' | 'TRANSFER';

export type TransactionStatus =
  | 'PENDING'
  | 'PROCESSING'
  | 'PENDING_VERIFICATION'
  | 'COMPLETED'
  | 'FAILED'
  | 'FLAGGED';

export interface BankTransaction {
  id: string;
  senderAccountNumber: string;
  receiverAccountNumber: string;
  amount: number;
  type: TransactionType;
  status: TransactionStatus;
  description: string | null;
  failureReason: string | null;
  referenceNumber: string | null;
  createdAt: string;
  completedAt: string | null;
}

export type PaymentStatus = 'CREATED' | 'PENDING' | 'COMPLETED' | 'FAILED' | 'REFUNDED';

export interface BankPayment {
  id: string;
  razorpayOrderId: string | null;
  razorpayPaymentId: string | null;
  accountNumber: string;
  amount: number;
  currency: string | null;
  status: PaymentStatus;
  description: string | null;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
}

export type AppRoute = 'overview' | 'accounts' | 'transactions' | 'payments' | 'ledger' | 'settings';

export interface TrialBalanceSummary {
  totalDebits: number;
  totalCredits: number;
  drift: number;
  balanced: boolean;
  inTransitClearingBalance: number;
  razorpayReceivableBalance: number;
  totalJournals: number;
  totalEntries: number;
  verifiedAt: string;
}

export interface LedgerEntryRow {
  id: string;
  journalId: string;
  referenceId: string;
  eventType: string;
  description: string;
  accountCode: string;
  accountType: 'ASSET' | 'LIABILITY' | 'CLEARING' | string;
  entryType: 'DEBIT' | 'CREDIT';
  amount: number;
  createdAt: string;
}

export interface ReconciliationItem {
  source: string;
  referenceId: string;
  accountNumber: string;
  amount: number;
  sourceStatus: string;
  reconciliationStatus: string;
  externalRef: string;
}

export interface ReconciliationReport {
  trialBalance: TrialBalanceSummary;
  matchedCount: number;
  missingCount: number;
  repairedCount: number;
  totalChecked: number;
  items: ReconciliationItem[];
  checkedAt: string;
}

export interface OutboxEventRow {
  id: string;
  topic: string;
  eventKey: string;
  status: 'PENDING' | 'SENT' | 'FAILED' | string;
  attempts: number;
  lastError: string;
  createdAt: string;
  sentAt: string;
}

export interface OutboxServiceSummary {
  pendingCount: number;
  sentCount: number;
  failedCount: number;
  totalCount: number;
  recentEvents: OutboxEventRow[];
  error?: string;
}

export interface OutboxOverview {
  transactionOutbox: OutboxServiceSummary;
  paymentOutbox: OutboxServiceSummary;
  checkedAt: string;
}

export interface ProofLabAttempt {
  thread: number;
  idempotencyKey: string;
  httpStatus: number;
  accepted: boolean;
  transactionId?: string | null;
  txStatus?: string | null;
  error?: string;
  latencyMs: number;
}

export interface DoubleSpendReport {
  experiment: string;
  concurrency: number;
  attackAmountPerRequest: number;
  balanceBefore: number;
  balanceAfter: number;
  acceptedCount: number;
  rejectedCount: number;
  actualDebited: number;
  expectedDebited: number;
  drift: number;
  passed: boolean;
  trialBalance: TrialBalanceSummary;
  attempts: ProofLabAttempt[];
}

export interface IdempotencyStormReport {
  experiment: string;
  concurrency: number;
  stormAmount: number;
  balanceBefore: number;
  balanceAfter: number;
  uniqueTransactionIds: string[];
  uniqueTransactionCount: number;
  actualDebited: number;
  expectedDebited: number;
  drift: number;
  passed: boolean;
  trialBalance: TrialBalanceSummary;
  attempts: ProofLabAttempt[];
}

export interface OutboxRecoveryReport {
  experiment: string;
  initialEvent: OutboxEventRow;
  finalEvent: OutboxEventRow;
  recovered: boolean;
  trialBalance: TrialBalanceSummary;
}

export type DateDisplayFormat = 'medium' | 'iso';
export type TableDensity = 'comfortable' | 'compact';

export interface UserPreferences {
  displayName: string;
  contactEmail: string;
  contactPhone: string;
  defaultAccountNumber: string;
  hideBalancesOnLoad: boolean;
  tableDensity: TableDensity;
  dateFormat: DateDisplayFormat;
  defaultPageSize: 10 | 20 | 50;
}

export interface BankingDataset {
  accounts: BankAccount[];
  transactions: BankTransaction[];
  payments: BankPayment[];
  source: 'demo' | 'api';
  lastSyncedAt: string;
}

export interface TransactionQuery {
  search?: string;
  accountNumber?: string;
  direction?: 'ALL' | 'CREDIT' | 'DEBIT';
  type?: 'ALL' | TransactionType;
  status?: 'ALL' | TransactionStatus;
  sortBy?: 'date_desc' | 'date_asc' | 'amount_desc' | 'amount_asc' | 'status';
  page?: number;
  pageSize?: number;
}

export interface PaymentQuery {
  search?: string;
  accountNumber?: string;
  status?: 'ALL' | PaymentStatus;
  currency?: string;
  sortBy?: 'date_desc' | 'date_asc' | 'amount_desc' | 'amount_asc';
  page?: number;
  pageSize?: number;
}

export interface PaginatedResult<T> {
  items: T[];
  total: number;
  page: number;
  pageSize: number;
  totalPages: number;
}

export interface BankNotification {
  id: string;
  accountNumber: string;
  category: string;
  subject: string;
  message: string;
  otp: string | null;
  createdAt: string;
}
