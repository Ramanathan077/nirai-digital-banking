import type {
  AccountStatus,
  AccountType,
  BankTransaction,
  DateDisplayFormat,
  PaymentStatus,
  TransactionStatus,
  TransactionType,
} from '../types/banking';

const currencyFormatters = new Map<string, Intl.NumberFormat>();
const dateMediumFormatter = new Intl.DateTimeFormat('en-US', {
  month: 'short',
  day: 'numeric',
  year: 'numeric',
});
const dateTimeMediumFormatter = new Intl.DateTimeFormat('en-US', {
  month: 'short',
  day: 'numeric',
  year: 'numeric',
  hour: 'numeric',
  minute: '2-digit',
});

export function formatCurrency(amount: number, currency = 'USD', masked = false): string {
  if (masked) {
    return '••••••';
  }
  const code = (currency || 'USD').toUpperCase();
  let formatter = currencyFormatters.get(code);
  if (!formatter) {
    formatter = new Intl.NumberFormat('en-US', {
      style: 'currency',
      currency: code,
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    });
    currencyFormatters.set(code, formatter);
  }
  return formatter.format(amount);
}

export function maskAccountNumber(accountNumber: string, revealed = false): string {
  const clean = accountNumber.trim();
  if (!clean) {
    return '••••';
  }
  if (revealed) {
    return clean.replace(/(\d{4})(?=\d)/g, '$1 ');
  }
  const tail = clean.slice(-4);
  return `•••• •••• ${tail}`;
}

export function formatDate(
  isoValue: string | null | undefined,
  format: DateDisplayFormat = 'medium',
  includeTime = false
): string {
  if (!isoValue) {
    return '—';
  }
  const date = new Date(isoValue);
  if (Number.isNaN(date.getTime())) {
    return '—';
  }
  if (format === 'iso') {
    return includeTime ? isoValue.slice(0, 16).replace('T', ' ') : isoValue.slice(0, 10);
  }
  return includeTime ? dateTimeMediumFormatter.format(date) : dateMediumFormatter.format(date);
}

export function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) {
    return 'AB';
  }
  if (parts.length === 1) {
    return parts[0].slice(0, 2).toUpperCase();
  }
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

const ACCOUNT_TYPE_LABELS: Record<AccountType, string> = {
  SAVINGS: 'Savings',
  CURRENT: 'Current',
  FIXED_DEPOSIT: 'Fixed Deposit',
};

export function formatAccountType(type: AccountType): string {
  return ACCOUNT_TYPE_LABELS[type];
}

const TRANSACTION_TYPE_LABELS: Record<TransactionType, string> = {
  DEPOSIT: 'Deposit',
  WITHDRAWAL: 'Withdrawal',
  PAYMENT: 'Payment',
  TRANSFER: 'Transfer',
};

export function formatTransactionType(type: TransactionType): string {
  return TRANSACTION_TYPE_LABELS[type];
}

export type StatusTone = 'success' | 'warning' | 'info' | 'danger' | 'neutral';

type AnyStatus = AccountStatus | TransactionStatus | PaymentStatus;

const STATUS_META: Record<AnyStatus, { label: string; tone: StatusTone }> = {
  ACTIVE: { label: 'Active', tone: 'success' },
  BLOCKED: { label: 'Blocked', tone: 'danger' },
  CLOSED: { label: 'Closed', tone: 'neutral' },
  PENDING: { label: 'Pending', tone: 'info' },
  PROCESSING: { label: 'Processing', tone: 'info' },
  PENDING_VERIFICATION: { label: 'OTP Required', tone: 'warning' },
  COMPLETED: { label: 'Completed', tone: 'success' },
  FAILED: { label: 'Failed', tone: 'danger' },
  FLAGGED: { label: 'Flagged', tone: 'danger' },
  CREATED: { label: 'Order Created', tone: 'warning' },
  REFUNDED: { label: 'Refunded', tone: 'neutral' },
};

export function getStatusMeta(status: AnyStatus): { label: string; tone: StatusTone } {
  return STATUS_META[status] ?? { label: status, tone: 'neutral' };
}

export type TransactionDirection = 'CREDIT' | 'DEBIT' | 'INTERNAL';

export function resolveTransactionDirection(
  tx: BankTransaction,
  ownedAccounts: Set<string>,
  selectedAccount?: string
): TransactionDirection {
  if (selectedAccount && selectedAccount !== 'ALL') {
    if (tx.receiverAccountNumber === selectedAccount && tx.senderAccountNumber !== selectedAccount) {
      return 'CREDIT';
    }
    return 'DEBIT';
  }

  const senderOwned = ownedAccounts.has(tx.senderAccountNumber);
  const receiverOwned = ownedAccounts.has(tx.receiverAccountNumber);

  if (senderOwned && receiverOwned) {
    return 'INTERNAL';
  }
  if (tx.type === 'DEPOSIT' || (!senderOwned && receiverOwned)) {
    return 'CREDIT';
  }
  return 'DEBIT';
}
