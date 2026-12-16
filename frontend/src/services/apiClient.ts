import type {
  BankAccount,
  BankNotification,
  BankPayment,
  BankTransaction,
  DoubleSpendReport,
  IdempotencyStormReport,
  LedgerEntryRow,
  OutboxOverview,
  OutboxRecoveryReport,
  ReconciliationReport,
  TrialBalanceSummary,
} from '../types/banking';

/**
 * Typed HTTP client aligned with the Spring Cloud API Gateway (:8080) routes.
 * Defaults to same-origin `/api/v1` so Vite dev/preview or Nginx proxies directly
 * without browser CORS friction, and supports external hosted URLs via VITE_API_BASE_URL.
 */
const DEFAULT_API_BASE_URL = '/api/v1';
const TOKEN_KEY = 'nirai.auth.accessToken.v1';

export function getAccessToken(): string | null {
  try { return window.localStorage.getItem(TOKEN_KEY); } catch { return null; }
}
export function setAccessToken(token: string): void { window.localStorage.setItem(TOKEN_KEY, token); }
export function clearAccessToken(): void { window.localStorage.removeItem(TOKEN_KEY); }

export function getApiBaseUrl(): string {
  return (import.meta.env.VITE_API_BASE_URL || DEFAULT_API_BASE_URL).replace(/\/+$/, '');
}

export function getGatewayOriginUrl(): string {
  const base = getApiBaseUrl();
  return base.replace(/\/api\/v1$/, '');
}

export function getEnvDataSource(): 'demo' | 'api' {
  return import.meta.env.VITE_DATA_SOURCE === 'api' ? 'api' : 'demo';
}

export function loadRazorpayCheckoutScript(): Promise<boolean> {
  if (typeof window !== 'undefined' && (window as unknown as { Razorpay?: unknown }).Razorpay) {
    return Promise.resolve(true);
  }
  return new Promise((resolve) => {
    const existing = document.querySelector<HTMLScriptElement>('script[data-razorpay-checkout="true"]');
    if (existing) {
      existing.addEventListener('load', () => resolve(true), { once: true });
      existing.addEventListener('error', () => resolve(false), { once: true });
      return;
    }
    const script = document.createElement('script');
    script.src = 'https://checkout.razorpay.com/v1/checkout.js';
    script.async = true;
    script.dataset.razorpayCheckout = 'true';
    script.onload = () => resolve(true);
    script.onerror = () => resolve(false);
    document.head.appendChild(script);
  });
}

export class ApiClientError extends Error {
  readonly status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
  }
}

async function fetchJson<T>(url: string, signal?: AbortSignal, method = 'GET', body?: unknown, extraHeaders?: Record<string, string>): Promise<T> {
  let response: Response;
  try {
    response = await fetch(url, {
      method,
      headers: {
        Accept: 'application/json',
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(getAccessToken() ? { Authorization: `Bearer ${getAccessToken()}` } : {}),
        ...extraHeaders,
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw err;
    }
    throw new ApiClientError(
      `Unable to reach API Gateway (${getGatewayOriginUrl() || 'same-origin'}). Ensure the backend services are running.`,
      0
    );
  }

  if (!response.ok) {
    let message = `API Gateway returned HTTP ${response.status}`;
    try {
      const errBody = (await response.json()) as { message?: string };
      if (errBody.message) {
        message = errBody.message;
      }
    } catch {
      // Fallback to status message when body is non-JSON
    }
    throw new ApiClientError(message, response.status);
  }
  if (response.headers.get('content-type')?.includes('text/plain')) {
    return (await response.text()) as T;
  }
  return (await response.json()) as T;
}

interface RawAccountResponse {
  id: string;
  accountNumber: string;
  accountHolderName: string;
  email: string;
  phone: string;
  accountType: BankAccount['accountType'];
  status: BankAccount['status'];
  balance: number | string;
  dailyTransactionLimit: number | string;
  createdAt: string;
  updatedAt?: string;
}

interface RawTransactionResponse {
  id: string;
  senderAccountNumber: string;
  receiverAccountNumber: string;
  amount: number | string;
  type: BankTransaction['type'];
  status: BankTransaction['status'];
  description: string | null;
  failureReason: string | null;
  referenceNumber: string | null;
  createdAt: string;
  completedAt: string | null;
}

interface RawPaymentResponse extends Omit<BankPayment, 'amount'> {
  amount: number | string;
}

function normalizePayment(raw: RawPaymentResponse): BankPayment {
  return { ...raw, amount: Number(raw.amount) };
}

export interface SandboxRecipient {
  accountNumber: string;
  label: string;
  accountType: string;
}

export const bankingApiClient = {
  async register(email: string, password: string): Promise<void> {
    await fetchJson(`${getApiBaseUrl()}/auth/register`, undefined, 'POST', { email, password });
  },
  async login(email: string, password: string): Promise<void> {
    const result = await fetchJson<{ accessToken: string }>(`${getApiBaseUrl()}/auth/login`, undefined, 'POST', { email, password });
    setAccessToken(result.accessToken);
  },
  async demoLogin(): Promise<{
    accessToken: string;
    sandboxEmail?: string;
    sandboxAccountNumber?: string;
    counterparties?: SandboxRecipient[];
  }> {
    const result = await fetchJson<{
      accessToken: string;
      sandboxEmail?: string;
      sandboxAccountNumber?: string;
      counterparties?: SandboxRecipient[];
    }>(`${getApiBaseUrl()}/auth/demo-login`, undefined, 'POST');
    setAccessToken(result.accessToken);
    return result;
  },
  async getSandboxRecipients(signal?: AbortSignal): Promise<SandboxRecipient[]> {
    return fetchJson<SandboxRecipient[]>(`${getApiBaseUrl()}/accounts/sandbox-recipients`, signal);
  },
  async createAccount(request: {
    accountHolderName: string; email: string; phone: string;
    accountType: 'SAVINGS' | 'CURRENT' | 'FIXED_DEPOSIT'; initialDeposit: number;
  }): Promise<RawAccountResponse> {
    return fetchJson(`${getApiBaseUrl()}/accounts`, undefined, 'POST', request);
  },
  async transfer(request: {
    senderAccountNumber: string; receiverAccountNumber: string; amount: number; description?: string;
  }): Promise<RawTransactionResponse> {
    return fetchJson(`${getApiBaseUrl()}/transactions/transfer`, undefined, 'POST', request, {
      'Idempotency-Key': crypto.randomUUID(),
    });
  },
  async createPaymentOrder(request: { accountNumber: string; amount: number; description?: string }): Promise<{
    paymentId: string; razorpayOrderId: string; amount: number | string; currency: string; status: string; razorpayKeyId: string;
  }> {
    return fetchJson(`${getApiBaseUrl()}/payments/create-order`, undefined, 'POST', request);
  },
  async verifyPayment(request: {
    razorpayOrderId: string; razorpayPaymentId: string; razorpaySignature: string;
  }): Promise<BankPayment> {
    const raw = await fetchJson<RawPaymentResponse>(`${getApiBaseUrl()}/payments/verify`, undefined, 'POST', request);
    return normalizePayment(raw);
  },
  async completeDemoPayment(
    paymentId: string,
    outcome: 'COMPLETED' | 'FAILED' = 'COMPLETED',
    reason?: string
  ): Promise<BankPayment> {
    const params = new URLSearchParams({ outcome });
    if (reason) params.set('reason', reason);
    const raw = await fetchJson<RawPaymentResponse>(
      `${getApiBaseUrl()}/payments/${encodeURIComponent(paymentId)}/demo-complete?${params.toString()}`,
      undefined,
      'POST'
    );
    return normalizePayment(raw);
  },
  async blockAccount(accountNumber: string): Promise<string> {
    return fetchJson(`${getApiBaseUrl()}/accounts/${encodeURIComponent(accountNumber)}/block`, undefined, 'PUT');
  },
  async unblockAccount(accountNumber: string): Promise<string> {
    return fetchJson(`${getApiBaseUrl()}/accounts/${encodeURIComponent(accountNumber)}/unblock`, undefined, 'PUT');
  },
  async verifyTransactionOtp(transactionId: string, otp: string): Promise<BankTransaction> {
    const raw = await fetchJson<RawTransactionResponse>(
      `${getApiBaseUrl()}/transactions/${encodeURIComponent(transactionId)}/verify?otp=${encodeURIComponent(otp.trim())}`,
      undefined,
      'POST'
    );
    return {
      ...raw,
      amount: Number(raw.amount),
    };
  },
  async getMyAccounts(signal?: AbortSignal): Promise<BankAccount[]> {
    const list = await fetchJson<RawAccountResponse[]>(`${getApiBaseUrl()}/accounts`, signal);
    return list.map((raw) => ({
      ...raw,
      balance: Number(raw.balance),
      dailyTransactionLimit: Number(raw.dailyTransactionLimit),
      updatedAt: raw.updatedAt ?? raw.createdAt,
    }));
  },
  async checkGatewayHealth(signal?: AbortSignal): Promise<{ status: string }> {
    const root = getGatewayOriginUrl();
    return fetchJson<{ status: string }>(`${root}/actuator/health`, signal);
  },

  async getAccountByNumber(accountNumber: string, signal?: AbortSignal): Promise<BankAccount> {
    const raw = await fetchJson<RawAccountResponse>(
      `${getApiBaseUrl()}/accounts/${encodeURIComponent(accountNumber)}`,
      signal
    );
    return {
      ...raw,
      balance: Number(raw.balance),
      dailyTransactionLimit: Number(raw.dailyTransactionLimit),
      updatedAt: raw.updatedAt ?? raw.createdAt,
    };
  },

  async getAccountBalance(accountNumber: string, signal?: AbortSignal): Promise<number> {
    const raw = await fetchJson<number | string>(
      `${getApiBaseUrl()}/accounts/${encodeURIComponent(accountNumber)}/balance`,
      signal
    );
    return Number(raw);
  },

  async getTransactionHistory(
    accountNumber: string,
    signal?: AbortSignal
  ): Promise<BankTransaction[]> {
    const list = await fetchJson<RawTransactionResponse[]>(
      `${getApiBaseUrl()}/transactions/account/${encodeURIComponent(accountNumber)}`,
      signal
    );
    return list.map((tx) => ({
      ...tx,
      amount: Number(tx.amount),
    }));
  },

  async getTransactionById(transactionId: string, signal?: AbortSignal): Promise<BankTransaction> {
    const raw = await fetchJson<RawTransactionResponse>(
      `${getApiBaseUrl()}/transactions/${encodeURIComponent(transactionId)}`,
      signal
    );
    return {
      ...raw,
      amount: Number(raw.amount),
    };
  },

  async getPaymentsForAccount(accountNumber: string, signal?: AbortSignal): Promise<BankPayment[]> {
    const list = await fetchJson<RawPaymentResponse[]>(
      `${getApiBaseUrl()}/payments/account/${encodeURIComponent(accountNumber)}`,
      signal
    );
    return list.map(normalizePayment);
  },

  async getNotificationsForAccount(accountNumber: string, signal?: AbortSignal): Promise<BankNotification[]> {
    return fetchJson<BankNotification[]>(
      `${getApiBaseUrl()}/notifications/account/${encodeURIComponent(accountNumber)}`,
      signal
    );
  },

  async getTrialBalance(signal?: AbortSignal): Promise<TrialBalanceSummary> {
    const raw = await fetchJson<Record<string, unknown>>(`${getApiBaseUrl()}/ledger/trial-balance`, signal);
    return normalizeTrialBalance(raw);
  },

  async getLedgerEntries(signal?: AbortSignal): Promise<LedgerEntryRow[]> {
    const list = await fetchJson<Array<Record<string, unknown>>>(`${getApiBaseUrl()}/ledger/entries`, signal);
    return list.map((row) => ({
      id: String(row.id ?? ''),
      journalId: String(row.journalId ?? ''),
      referenceId: String(row.referenceId ?? ''),
      eventType: String(row.eventType ?? ''),
      description: String(row.description ?? ''),
      accountCode: String(row.accountCode ?? ''),
      accountType: String(row.accountType ?? ''),
      entryType: (String(row.entryType ?? 'DEBIT') === 'CREDIT' ? 'CREDIT' : 'DEBIT'),
      amount: Number(row.amount ?? 0),
      createdAt: String(row.createdAt ?? ''),
    }));
  },

  async getReconciliation(signal?: AbortSignal): Promise<ReconciliationReport> {
    const raw = await fetchJson<Record<string, unknown>>(`${getApiBaseUrl()}/ledger/reconciliation`, signal);
    return normalizeReconciliation(raw);
  },

  async repairReconciliation(): Promise<ReconciliationReport> {
    const raw = await fetchJson<Record<string, unknown>>(
      `${getApiBaseUrl()}/ledger/reconciliation/repair`,
      undefined,
      'POST'
    );
    return normalizeReconciliation(raw);
  },

  async getOutboxStatus(signal?: AbortSignal): Promise<OutboxOverview> {
    return fetchJson<OutboxOverview>(`${getApiBaseUrl()}/ledger/outbox`, signal);
  },

  async runDoubleSpendLab(payload: {
    senderAccountNumber: string;
    receiverAccountNumber: string;
    concurrency?: number;
  }): Promise<DoubleSpendReport> {
    const raw = await fetchJson<Record<string, unknown>>(
      `${getApiBaseUrl()}/ledger/proof-lab/double-spend`,
      undefined,
      'POST',
      payload
    );
    return {
      ...(raw as unknown as DoubleSpendReport),
      attackAmountPerRequest: Number(raw.attackAmountPerRequest ?? 0),
      balanceBefore: Number(raw.balanceBefore ?? 0),
      balanceAfter: Number(raw.balanceAfter ?? 0),
      actualDebited: Number(raw.actualDebited ?? 0),
      expectedDebited: Number(raw.expectedDebited ?? 0),
      drift: Number(raw.drift ?? 0),
      trialBalance: normalizeTrialBalance((raw.trialBalance ?? {}) as Record<string, unknown>),
    };
  },

  async runIdempotencyStorm(payload: {
    senderAccountNumber: string;
    receiverAccountNumber: string;
    amount?: number;
    concurrency?: number;
  }): Promise<IdempotencyStormReport> {
    const raw = await fetchJson<Record<string, unknown>>(
      `${getApiBaseUrl()}/ledger/proof-lab/idempotency-storm`,
      undefined,
      'POST',
      payload
    );
    return {
      ...(raw as unknown as IdempotencyStormReport),
      stormAmount: Number(raw.stormAmount ?? 0),
      balanceBefore: Number(raw.balanceBefore ?? 0),
      balanceAfter: Number(raw.balanceAfter ?? 0),
      actualDebited: Number(raw.actualDebited ?? 0),
      expectedDebited: Number(raw.expectedDebited ?? 0),
      drift: Number(raw.drift ?? 0),
      trialBalance: normalizeTrialBalance((raw.trialBalance ?? {}) as Record<string, unknown>),
    };
  },

  async runOutboxRecovery(): Promise<OutboxRecoveryReport> {
    const raw = await fetchJson<Record<string, unknown>>(
      `${getApiBaseUrl()}/ledger/proof-lab/outbox-recovery`,
      undefined,
      'POST'
    );
    return {
      ...(raw as unknown as OutboxRecoveryReport),
      trialBalance: normalizeTrialBalance((raw.trialBalance ?? {}) as Record<string, unknown>),
    };
  },
};

function normalizeTrialBalance(raw: Record<string, unknown>): TrialBalanceSummary {
  return {
    totalDebits: Number(raw.totalDebits ?? 0),
    totalCredits: Number(raw.totalCredits ?? 0),
    drift: Number(raw.drift ?? 0),
    balanced: Boolean(raw.balanced),
    inTransitClearingBalance: Number(raw.inTransitClearingBalance ?? 0),
    razorpayReceivableBalance: Number(raw.razorpayReceivableBalance ?? 0),
    totalJournals: Number(raw.totalJournals ?? 0),
    totalEntries: Number(raw.totalEntries ?? 0),
    verifiedAt: String(raw.verifiedAt ?? ''),
  };
}

function normalizeReconciliation(raw: Record<string, unknown>): ReconciliationReport {
  const rawItems = Array.isArray(raw.items) ? (raw.items as Array<Record<string, unknown>>) : [];
  return {
    trialBalance: normalizeTrialBalance((raw.trialBalance ?? {}) as Record<string, unknown>),
    matchedCount: Number(raw.matchedCount ?? 0),
    missingCount: Number(raw.missingCount ?? 0),
    repairedCount: Number(raw.repairedCount ?? 0),
    totalChecked: Number(raw.totalChecked ?? 0),
    checkedAt: String(raw.checkedAt ?? ''),
    items: rawItems.map((item) => ({
      source: String(item.source ?? ''),
      referenceId: String(item.referenceId ?? ''),
      accountNumber: String(item.accountNumber ?? ''),
      amount: Number(item.amount ?? 0),
      sourceStatus: String(item.sourceStatus ?? ''),
      reconciliationStatus: String(item.reconciliationStatus ?? ''),
      externalRef: String(item.externalRef ?? ''),
    })),
  };
}
