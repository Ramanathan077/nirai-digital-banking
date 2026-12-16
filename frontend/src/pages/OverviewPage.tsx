import {
  ArrowDownLeft,
  ArrowRight,
  ArrowUpRight,
  Eye,
  EyeOff,
  Repeat,
  ShieldAlert,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { AccountCard } from '../components/AccountCard';
import { DetailDrawer } from '../components/DetailDrawer';
import { PaymentDetailContent } from '../components/PaymentDetailContent';
import { EmptyState } from '../components/StateViews';
import { StatusBadge } from '../components/StatusBadge';
import { TransactionDetailContent } from '../components/TransactionDetailContent';
import type {
  AppRoute,
  BankAccount,
  BankPayment,
  BankTransaction,
  UserPreferences,
} from '../types/banking';
import {
  formatCurrency,
  formatDate,
  formatTransactionType,
  maskAccountNumber,
  resolveTransactionDirection,
} from '../utils/formatters';

interface OverviewPageProps {
  accounts: BankAccount[];
  transactions: BankTransaction[];
  payments: BankPayment[];
  balancesHidden: boolean;
  preferences: UserPreferences;
  currency?: string;
  canVerifyOtp?: boolean;
  canSettleDemo?: boolean;
  onTransactionUpdated?: () => void;
  onToggleBalances: () => void;
  onNavigate: (route: AppRoute, params?: Record<string, string | undefined>) => void;
}

export default function OverviewPage({
  accounts,
  transactions,
  payments,
  balancesHidden,
  preferences,
  currency = 'USD',
  canVerifyOtp = false,
  canSettleDemo = false,
  onTransactionUpdated,
  onToggleBalances,
  onNavigate,
}: OverviewPageProps) {
  const [selectedTx, setSelectedTx] = useState<BankTransaction | null>(null);
  const [selectedPayment, setSelectedPayment] = useState<BankPayment | null>(null);

  const metrics = useMemo(() => {
    const ownedSet = new Set(accounts.map((a) => a.accountNumber));
    const activeAccounts = accounts.filter((a) => a.status === 'ACTIVE');
    const blockedCount = accounts.filter((a) => a.status === 'BLOCKED').length;

    const totalBalance = accounts.reduce((sum, acc) => sum + acc.balance, 0);
    const totalDailyLimit = activeAccounts.reduce((sum, acc) => sum + acc.dailyTransactionLimit, 0);

    // Outbound usage per account for the latest ledger date
    const latestDateKey =
      transactions.length > 0 ? transactions[0].createdAt.slice(0, 10) : '';
    const dailyUsedByAccount = new Map<string, number>();

    let totalInflows = 0;
    let totalOutflows = 0;
    let completedCount = 0;
    let attentionCount = 0;
    const typeCounts: Record<BankTransaction['type'], number> = {
      TRANSFER: 0,
      PAYMENT: 0,
      DEPOSIT: 0,
      WITHDRAWAL: 0,
    };

    for (const tx of transactions) {
      typeCounts[tx.type] += 1;

      if (tx.status === 'COMPLETED') {
        completedCount += 1;
        const dir = resolveTransactionDirection(tx, ownedSet);
        if (dir === 'CREDIT') {
          totalInflows += tx.amount;
        } else if (dir === 'DEBIT') {
          totalOutflows += tx.amount;
        }
      }

      if (tx.status === 'PENDING_VERIFICATION' || tx.status === 'FLAGGED' || tx.status === 'FAILED') {
        attentionCount += 1;
      }

      if (
        latestDateKey &&
        tx.createdAt.startsWith(latestDateKey) &&
        tx.status !== 'FAILED' &&
        tx.status !== 'FLAGGED'
      ) {
        dailyUsedByAccount.set(
          tx.senderAccountNumber,
          (dailyUsedByAccount.get(tx.senderAccountNumber) ?? 0) + tx.amount
        );
      }
    }

    const totalDailyUsed = activeAccounts.reduce(
      (sum, acc) => sum + (dailyUsedByAccount.get(acc.accountNumber) ?? 0),
      0
    );

    const flowSum = totalInflows + totalOutflows;
    const inflowPct = flowSum > 0 ? Math.round((totalInflows / flowSum) * 100) : 50;

    return {
      ownedSet,
      activeCount: activeAccounts.length,
      blockedCount,
      totalBalance,
      totalDailyLimit,
      totalDailyUsed,
      dailyUsedByAccount,
      totalInflows,
      totalOutflows,
      inflowPct,
      outflowPct: 100 - inflowPct,
      completedCount,
      attentionCount,
      typeCounts,
    };
  }, [accounts, transactions]);

  const recentTransactions = useMemo(
    () =>
      [...transactions]
        .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))
        .slice(0, 6),
    [transactions]
  );

  const recentPayments = useMemo(
    () =>
      [...payments]
        .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))
        .slice(0, 5),
    [payments]
  );

  const completedPaymentVolume = useMemo(
    () =>
      payments
        .filter((p) => p.status === 'COMPLETED')
        .reduce((sum, p) => sum + p.amount, 0),
    [payments]
  );

  return (
    <>
      <section className="overview-hero" aria-label="Balance summary and cash flow">
        <div className="card card-padded">
          <div className="balance-header">
            <span className="balance-label">Total balance across {accounts.length} accounts</span>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              onClick={onToggleBalances}
            >
              {balancesHidden ? <Eye size={14} /> : <EyeOff size={14} />}
              <span>{balancesHidden ? 'Show' : 'Hide'}</span>
            </button>
          </div>

          <div className="balance-figure-row">
            <span className="balance-amount tabular-nums">
              {formatCurrency(metrics.totalBalance, currency, balancesHidden)}
            </span>
            <span className="balance-currency">{currency}</span>
          </div>

          <div className="balance-meta-row">
            <div className="meta-stat">
              <span className="meta-stat-label">Account status</span>
              <span className="meta-stat-value">
                {metrics.activeCount} Active
                {metrics.blockedCount > 0 ? ` · ${metrics.blockedCount} Blocked` : ''}
              </span>
            </div>
            <div className="meta-stat">
              <span className="meta-stat-label">Combined daily limit</span>
              <span className="meta-stat-value tabular-nums">
                {formatCurrency(metrics.totalDailyLimit, currency, balancesHidden)}
              </span>
            </div>
            <div className="meta-stat">
              <span className="meta-stat-label">Primary holder</span>
              <span className="meta-stat-value">{preferences.displayName}</span>
            </div>
          </div>
        </div>

        <div className="card card-padded" style={{ display: 'flex', flexDirection: 'column', justifyContent: 'space-between', gap: 'var(--space-4)' }}>
          <div>
            <div className="card-header" style={{ marginBottom: 'var(--space-2)' }}>
              <h2 className="card-title">Completed Cash Flow</h2>
              <span className="field-hint">External ledger</span>
            </div>
            <p className="card-subtitle">
              Credits vs. debits across settled transactions (excluding internal rebalances).
            </p>
          </div>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-3)' }}>
            <div className="flow-bar-track" aria-hidden="true">
              <div className="flow-bar-in" style={{ width: `${metrics.inflowPct}%` }} />
              <div className="flow-bar-out" style={{ width: `${metrics.outflowPct}%` }} />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-3)' }}>
              <div>
                <div className="field-hint" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                  <span style={{ width: 8, height: 8, borderRadius: '50%', backgroundColor: 'var(--color-accent)', display: 'inline-block' }} />
                  Inflows
                </div>
                <div className="meta-stat-value tabular-nums" style={{ marginTop: 2 }}>
                  {formatCurrency(metrics.totalInflows, currency, balancesHidden)}
                </div>
              </div>
              <div>
                <div className="field-hint" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                  <span style={{ width: 8, height: 8, borderRadius: '50%', backgroundColor: 'var(--color-deep-green)', display: 'inline-block' }} />
                  Outflows
                </div>
                <div className="meta-stat-value tabular-nums" style={{ marginTop: 2 }}>
                  {formatCurrency(metrics.totalOutflows, currency, balancesHidden)}
                </div>
              </div>
            </div>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', paddingTop: 'var(--space-3)', borderTop: '1px solid var(--color-border)' }}>
            <span className="field-hint">
              Net flow:{' '}
              <strong style={{ color: 'var(--color-deep-green)' }} className="tabular-nums">
                {balancesHidden
                  ? '••••••'
                  : `${metrics.totalInflows >= metrics.totalOutflows ? '+' : '-'}${formatCurrency(
                      Math.abs(metrics.totalInflows - metrics.totalOutflows),
                      currency
                    )}`}
              </strong>
            </span>
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={() => onNavigate('transactions')}
            >
              <span>Inspect ledger</span>
              <ArrowRight size={14} />
            </button>
          </div>
        </div>
      </section>

      <section aria-label="Account overview">
        <div className="card-header">
          <div>
            <h2 className="card-title">Accounts</h2>
            <p className="card-subtitle">Balances and daily limits by account type</p>
          </div>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            onClick={() => onNavigate('accounts')}
          >
            <span>All accounts</span>
            <ArrowRight size={14} />
          </button>
        </div>

        {accounts.length === 0 ? (
          <div className="card">
            <EmptyState
              title="No accounts yet"
              description="Use the New account form above to open your first bank account."
            />
          </div>
        ) : (
          <div className="accounts-grid">
            {accounts.map((account) => (
              <AccountCard
                key={account.id}
                account={account}
                dailyUsed={metrics.dailyUsedByAccount.get(account.accountNumber) ?? 0}
                balancesHidden={balancesHidden}
                currency={currency}
                onSelect={(acc) => onNavigate('accounts', { selected: acc.accountNumber })}
              />
            ))}
          </div>
        )}
      </section>

      <section className="dashboard-split" aria-label="Recent activity">
        <div className="card card-padded">
          <div className="card-header">
            <div>
              <h2 className="card-title">Recent Transactions</h2>
              <p className="card-subtitle">Latest account transfers, deposits, and payments</p>
            </div>
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={() => onNavigate('transactions')}
            >
              <span>View all</span>
              <ArrowRight size={14} />
            </button>
          </div>

          {recentTransactions.length === 0 ? (
            <EmptyState
              title="No recent transactions"
              description="Transactions recorded in transaction_db will appear here."
            />
          ) : (
            <div className="ledger-list">
              {recentTransactions.map((tx) => {
                const direction = resolveTransactionDirection(tx, metrics.ownedSet);
                const isCredit = direction === 'CREDIT';
                const isInternal = direction === 'INTERNAL';
                const isAlert = tx.status === 'FLAGGED' || tx.status === 'FAILED';
                const counterparty = isCredit
                  ? tx.senderAccountNumber
                  : tx.receiverAccountNumber;

                return (
                  <button
                    key={tx.id}
                    type="button"
                    className="ledger-row"
                    onClick={() => setSelectedTx(tx)}
                  >
                    <div className="ledger-row-left">
                      <div
                        className={`ledger-icon${
                          isAlert
                            ? ' ledger-icon--flagged'
                            : isCredit
                              ? ' ledger-icon--credit'
                              : ''
                        }`}
                        aria-hidden="true"
                      >
                        {isAlert ? (
                          <ShieldAlert size={17} />
                        ) : isInternal ? (
                          <Repeat size={16} />
                        ) : isCredit ? (
                          <ArrowDownLeft size={17} />
                        ) : (
                          <ArrowUpRight size={17} />
                        )}
                      </div>
                      <div style={{ minWidth: 0 }}>
                        <div className="ledger-primary truncate">
                          {tx.description || formatTransactionType(tx.type)}
                        </div>
                        <div className="ledger-secondary">
                          <span>{formatDate(tx.createdAt, preferences.dateFormat)}</span>
                          <span>·</span>
                          <span className="mono-text">{maskAccountNumber(counterparty)}</span>
                          {tx.status !== 'COMPLETED' ? <StatusBadge status={tx.status} /> : null}
                        </div>
                      </div>
                    </div>

                    <div className="ledger-row-right">
                      <span
                        className={`tabular-nums ${
                          isCredit ? 'amount-credit' : 'amount-debit'
                        }`}
                      >
                        {balancesHidden
                          ? '••••••'
                          : `${isCredit ? '+' : isInternal ? '' : '-'}${formatCurrency(
                              tx.amount,
                              currency
                            )}`}
                      </span>
                      <span className="field-hint">{formatTransactionType(tx.type)}</span>
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        <div className="card card-padded">
          <div className="card-header">
            <div>
              <h2 className="card-title">Recent Payments</h2>
              <p className="card-subtitle">Gateway order settlements</p>
            </div>
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={() => onNavigate('payments')}
            >
              <span>View all</span>
              <ArrowRight size={14} />
            </button>
          </div>

          {recentPayments.length === 0 ? (
            <EmptyState
              title="No payment orders"
              description="Gateway payment records from payment_db will appear here."
            />
          ) : (
            <div className="ledger-list">
              {recentPayments.map((payment) => (
                <button
                  key={payment.id}
                  type="button"
                  className="ledger-row"
                  onClick={() => setSelectedPayment(payment)}
                >
                  <div className="ledger-row-left">
                    <div style={{ minWidth: 0 }}>
                      <div className="ledger-primary truncate">
                        {payment.description || 'Gateway Order'}
                      </div>
                      <div className="ledger-secondary">
                        <span>{formatDate(payment.createdAt, preferences.dateFormat)}</span>
                        <span>·</span>
                        <span className="mono-text">
                          {payment.razorpayOrderId || payment.id.slice(0, 10)}
                        </span>
                      </div>
                    </div>
                  </div>

                  <div className="ledger-row-right">
                    <span className="amount-debit tabular-nums">
                      {formatCurrency(
                        payment.amount,
                        payment.currency || currency,
                        balancesHidden
                      )}
                    </span>
                    <StatusBadge status={payment.status} />
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>
      </section>

      <section aria-label="Financial insights">
        <div className="card-header">
          <div>
            <h2 className="card-title">Financial Insights</h2>
            <p className="card-subtitle">Metrics derived directly from account, transaction, and payment records</p>
          </div>
        </div>

        <div className="insights-grid">
          <div className="card card-padded">
            <div className="stat-tile-label">Transaction activity mix</div>
            <div className="stat-tile-value tabular-nums">{transactions.length} records</div>
            <div
              style={{
                display: 'flex',
                flexWrap: 'wrap',
                gap: 'var(--space-2)',
                marginTop: 'var(--space-3)',
                fontSize: 'var(--text-xs)',
                color: 'var(--color-text-secondary)',
              }}
            >
              <span>Transfers: {metrics.typeCounts.TRANSFER}</span>
              <span>·</span>
              <span>Payments: {metrics.typeCounts.PAYMENT}</span>
              <span>·</span>
              <span>Deposits: {metrics.typeCounts.DEPOSIT}</span>
              <span>·</span>
              <span>Withdrawals: {metrics.typeCounts.WITHDRAWAL}</span>
            </div>
          </div>

          <div className="card card-padded">
            <div className="stat-tile-label">Verification &amp; fraud checks</div>
            <div className="stat-tile-value tabular-nums">
              {metrics.completedCount} settled
            </div>
            <p className="field-hint" style={{ marginTop: 'var(--space-3)' }}>
              {metrics.attentionCount} transaction{metrics.attentionCount === 1 ? '' : 's'} currently
              pending OTP verification, flagged, or failed.
            </p>
          </div>

          <div className="card card-padded">
            <div className="stat-tile-label">Completed gateway settlements</div>
            <div className="stat-tile-value tabular-nums">
              {formatCurrency(completedPaymentVolume, currency, balancesHidden)}
            </div>
            <p className="field-hint" style={{ marginTop: 'var(--space-3)' }}>
              Latest daily usage: {formatCurrency(metrics.totalDailyUsed, currency, balancesHidden)} of{' '}
              {formatCurrency(metrics.totalDailyLimit, currency, balancesHidden)} limit.
            </p>
          </div>
        </div>
      </section>

      <DetailDrawer
        open={selectedTx !== null}
        title="Transaction Details"
        subtitle="transaction_db.transactions record"
        onClose={() => setSelectedTx(null)}
      >
        {selectedTx ? (
          <TransactionDetailContent
            transaction={selectedTx}
            accounts={accounts}
            balancesHidden={balancesHidden}
            dateFormat={preferences.dateFormat}
            currency={currency}
            canVerifyOtp={canVerifyOtp}
            onTransactionUpdated={onTransactionUpdated}
          />
        ) : null}
      </DetailDrawer>

      <DetailDrawer
        open={selectedPayment !== null}
        title="Payment Order Details"
        subtitle="payment_db.payments record"
        onClose={() => setSelectedPayment(null)}
      >
        {selectedPayment ? (
          <PaymentDetailContent
            payment={selectedPayment}
            balancesHidden={balancesHidden}
            dateFormat={preferences.dateFormat}
            canSettleDemo={canSettleDemo}
            onPaymentUpdated={onTransactionUpdated}
          />
        ) : null}
      </DetailDrawer>
    </>
  );
}
