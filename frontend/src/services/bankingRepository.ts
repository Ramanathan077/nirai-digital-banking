import { DEMO_ACCOUNTS, DEMO_PAYMENTS, DEMO_TRANSACTIONS } from '../data/mockBankingData';
import type {
  BankAccount,
  BankingDataset,
  BankPayment,
  BankTransaction,
  PaginatedResult,
  PaymentQuery,
  TransactionQuery,
} from '../types/banking';
import { resolveTransactionDirection } from '../utils/formatters';
import { bankingApiClient, getEnvDataSource } from './apiClient';

export interface LoadDatasetOptions {
  mode?: 'demo' | 'api';
  trackedAccountNumbers?: string[];
  simulateError?: boolean;
  delayMs?: number;
  signal?: AbortSignal;
}

/**
 * Clean data-access abstraction separating UI components from demo vs live API data sources.
 * In `api` mode, queries the existing API Gateway endpoints:
 *   - GET /api/v1/accounts/{accountNumber}
 *   - GET /api/v1/transactions/account/{accountNumber}
 */
export async function loadBankingDataset(options?: LoadDatasetOptions): Promise<BankingDataset> {
  if (options?.delayMs && options.delayMs > 0) {
    await new Promise<void>((resolve, reject) => {
      const timer = window.setTimeout(resolve, options.delayMs);
      options.signal?.addEventListener(
        'abort',
        () => {
          window.clearTimeout(timer);
          reject(new DOMException('Request aborted', 'AbortError'));
        },
        { once: true }
      );
    });
  }

  if (options?.simulateError) {
    throw new Error('Unable to load ledger data. Please check your connection and try again.');
  }

  const mode = options?.mode ?? getEnvDataSource();
  if (mode === 'api') {
    const myAccounts = await bankingApiClient.getMyAccounts(options?.signal);
    const byNumber = new Map<string, BankAccount>();
    for (const acc of myAccounts) {
      byNumber.set(acc.accountNumber, acc);
    }

    const extraAccountNumbers = (options?.trackedAccountNumbers ?? [])
      .map((n) => n.trim())
      .filter((n) => n.length > 0 && !byNumber.has(n));

    if (extraAccountNumbers.length > 0) {
      const settledExtras = await Promise.allSettled(
        extraAccountNumbers.map((num) => bankingApiClient.getAccountByNumber(num, options?.signal))
      );
      for (const result of settledExtras) {
        if (result.status === 'fulfilled') {
          byNumber.set(result.value.accountNumber, result.value);
        }
      }
    }

    const accounts = Array.from(byNumber.values());
    const accountNumbers = accounts.map((a) => a.accountNumber);

    const historyResults = await Promise.all(
      accountNumbers.map((num) => bankingApiClient.getTransactionHistory(num, options?.signal))
    );
    const paymentResults = await Promise.all(
      accountNumbers.map((num) => bankingApiClient.getPaymentsForAccount(num, options?.signal))
    );

    const txById = new Map<string, BankTransaction>();
    for (const list of historyResults) {
      for (const tx of list) {
        txById.set(tx.id, tx);
      }
    }

    const dedupedTransactions = Array.from(txById.values()).sort(
      (a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)
    );

    return {
      accounts,
      transactions: dedupedTransactions,
      payments: Array.from(
        new Map(paymentResults.flat().map((payment) => [payment.id, payment])).values()
      ).sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)),
      source: 'api',
      lastSyncedAt: new Date().toISOString(),
    };
  }

  return {
    accounts: DEMO_ACCOUNTS,
    transactions: DEMO_TRANSACTIONS,
    payments: DEMO_PAYMENTS,
    source: 'demo',
    lastSyncedAt: new Date().toISOString(),
  };
}

export function queryTransactions(
  transactions: BankTransaction[],
  accounts: BankAccount[],
  query: TransactionQuery
): PaginatedResult<BankTransaction> {
  const ownedAccounts = new Set(accounts.map((a) => a.accountNumber));
  const search = (query.search || '').trim().toLowerCase();
  const accountFilter = query.accountNumber && query.accountNumber !== 'ALL' ? query.accountNumber : undefined;
  const directionFilter = query.direction || 'ALL';
  const typeFilter = query.type || 'ALL';
  const statusFilter = query.status || 'ALL';

  const filtered = transactions.filter((tx) => {
    if (
      accountFilter &&
      tx.senderAccountNumber !== accountFilter &&
      tx.receiverAccountNumber !== accountFilter
    ) {
      return false;
    }

    if (directionFilter !== 'ALL') {
      const dir = resolveTransactionDirection(tx, ownedAccounts, accountFilter);
      if (directionFilter === 'CREDIT' && dir !== 'CREDIT') {
        return false;
      }
      if (directionFilter === 'DEBIT' && dir !== 'DEBIT') {
        return false;
      }
    }

    if (typeFilter !== 'ALL' && tx.type !== typeFilter) {
      return false;
    }

    if (statusFilter !== 'ALL' && tx.status !== statusFilter) {
      return false;
    }

    if (search) {
      const haystack = [
        tx.description || '',
        tx.referenceNumber || '',
        tx.id,
        tx.senderAccountNumber,
        tx.receiverAccountNumber,
        tx.type,
        tx.status,
      ]
        .join(' ')
        .toLowerCase();
      if (!haystack.includes(search)) {
        return false;
      }
    }

    return true;
  });

  const sortBy = query.sortBy || 'date_desc';
  const sorted = [...filtered].sort((a, b) => {
    switch (sortBy) {
      case 'date_asc':
        return Date.parse(a.createdAt) - Date.parse(b.createdAt);
      case 'amount_desc':
        return b.amount - a.amount;
      case 'amount_asc':
        return a.amount - b.amount;
      case 'status':
        return a.status.localeCompare(b.status);
      case 'date_desc':
      default:
        return Date.parse(b.createdAt) - Date.parse(a.createdAt);
    }
  });

  const pageSize = query.pageSize || 10;
  const total = sorted.length;
  const totalPages = Math.max(1, Math.ceil(total / pageSize));
  const page = Math.min(Math.max(1, query.page || 1), totalPages);
  const start = (page - 1) * pageSize;

  return {
    items: sorted.slice(start, start + pageSize),
    total,
    page,
    pageSize,
    totalPages,
  };
}

export function queryPayments(
  payments: BankPayment[],
  query: PaymentQuery
): PaginatedResult<BankPayment> {
  const search = (query.search || '').trim().toLowerCase();
  const accountFilter = query.accountNumber && query.accountNumber !== 'ALL' ? query.accountNumber : undefined;
  const statusFilter = query.status || 'ALL';
  const currencyFilter = query.currency && query.currency !== 'ALL' ? query.currency : undefined;

  const filtered = payments.filter((payment) => {
    if (accountFilter && payment.accountNumber !== accountFilter) {
      return false;
    }
    if (statusFilter !== 'ALL' && payment.status !== statusFilter) {
      return false;
    }
    if (currencyFilter && (payment.currency || 'USD') !== currencyFilter) {
      return false;
    }
    if (search) {
      const haystack = [
        payment.description || '',
        payment.razorpayOrderId || '',
        payment.razorpayPaymentId || '',
        payment.accountNumber,
        payment.id,
        payment.status,
      ]
        .join(' ')
        .toLowerCase();
      if (!haystack.includes(search)) {
        return false;
      }
    }
    return true;
  });

  const sortBy = query.sortBy || 'date_desc';
  const sorted = [...filtered].sort((a, b) => {
    switch (sortBy) {
      case 'date_asc':
        return Date.parse(a.createdAt) - Date.parse(b.createdAt);
      case 'amount_desc':
        return b.amount - a.amount;
      case 'amount_asc':
        return a.amount - b.amount;
      case 'date_desc':
      default:
        return Date.parse(b.createdAt) - Date.parse(a.createdAt);
    }
  });

  const pageSize = query.pageSize || 10;
  const total = sorted.length;
  const totalPages = Math.max(1, Math.ceil(total / pageSize));
  const page = Math.min(Math.max(1, query.page || 1), totalPages);
  const start = (page - 1) * pageSize;

  return {
    items: sorted.slice(start, start + pageSize),
    total,
    page,
    pageSize,
    totalPages,
  };
}
