import { Search, X } from 'lucide-react';
import { useMemo, useState } from 'react';
import { DetailDrawer } from '../components/DetailDrawer';
import { Pagination } from '../components/Pagination';
import { PaymentDetailContent } from '../components/PaymentDetailContent';
import { EmptyState } from '../components/StateViews';
import { StatusBadge } from '../components/StatusBadge';
import { queryPayments } from '../services/bankingRepository';
import type {
  BankAccount,
  BankPayment,
  PaymentQuery,
  PaymentStatus,
  UserPreferences,
} from '../types/banking';
import {
  formatAccountType,
  formatCurrency,
  formatDate,
  maskAccountNumber,
} from '../utils/formatters';

interface PaymentsPageProps {
  accounts: BankAccount[];
  payments: BankPayment[];
  balancesHidden: boolean;
  preferences: UserPreferences;
  currency?: string;
  canSettleDemo?: boolean;
  onPaymentUpdated?: () => void;
}

export default function PaymentsPage({
  accounts,
  payments,
  balancesHidden,
  preferences,
  currency: defaultCurrency = 'USD',
  canSettleDemo = false,
  onPaymentUpdated,
}: PaymentsPageProps) {
  const [search, setSearch] = useState('');
  const [accountNumber, setAccountNumber] = useState('ALL');
  const [status, setStatus] = useState<'ALL' | PaymentStatus>('ALL');
  const [currency, setCurrency] = useState('ALL');
  const [sortBy, setSortBy] = useState<NonNullable<PaymentQuery['sortBy']>>('date_desc');
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState<number>(preferences.defaultPageSize);
  const [selectedPayment, setSelectedPayment] = useState<BankPayment | null>(null);

  const currencies = useMemo(() => {
    const set = new Set<string>();
    for (const p of payments) {
      if (p.currency) {
        set.add(p.currency);
      }
    }
    return Array.from(set);
  }, [payments]);

  const summary = useMemo(() => {
    let completedTotal = 0;
    let activeOrders = 0;
    let failedOrRefunded = 0;

    for (const p of payments) {
      if (p.status === 'COMPLETED') {
        completedTotal += p.amount;
      } else if (p.status === 'CREATED' || p.status === 'PENDING') {
        activeOrders += 1;
      } else if (p.status === 'FAILED' || p.status === 'REFUNDED') {
        failedOrRefunded += 1;
      }
    }

    return {
      completedTotal,
      activeOrders,
      failedOrRefunded,
      totalOrders: payments.length,
    };
  }, [payments]);

  const result = useMemo(
    () =>
      queryPayments(payments, {
        search,
        accountNumber,
        status,
        currency,
        sortBy,
        page,
        pageSize,
      }),
    [payments, search, accountNumber, status, currency, sortBy, page, pageSize]
  );

  const hasActiveFilters =
    search.trim() !== '' || accountNumber !== 'ALL' || status !== 'ALL' || currency !== 'ALL';

  const resetFilters = () => {
    setSearch('');
    setAccountNumber('ALL');
    setStatus('ALL');
    setCurrency('ALL');
    setSortBy('date_desc');
    setPage(1);
  };

  return (
    <>
      <section className="stats-strip" aria-label="Payment settlement totals">
        <div className="stat-tile">
          <div className="stat-tile-label">Completed settlements</div>
          <div className="stat-tile-value tabular-nums">
            {formatCurrency(summary.completedTotal, defaultCurrency, balancesHidden)}
          </div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Open / pending orders</div>
          <div className="stat-tile-value tabular-nums">{summary.activeOrders}</div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Failed / refunded</div>
          <div className="stat-tile-value tabular-nums">{summary.failedOrRefunded}</div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Total payment records</div>
          <div className="stat-tile-value tabular-nums">{summary.totalOrders}</div>
        </div>
      </section>

      <div className="filter-toolbar" role="region" aria-label="Payment filters">
        <div className="filter-search-wrap">
          <Search size={16} className="filter-search-icon" aria-hidden="true" />
          <input
            type="search"
            className="input input-sm"
            placeholder="Search description, Razorpay order ID, or account..."
            value={search}
            onChange={(e) => {
              setSearch(e.target.value);
              setPage(1);
            }}
            aria-label="Search payments"
          />
        </div>

        <div className="filter-select-group">
          <select
            className="select select-sm"
            value={accountNumber}
            onChange={(e) => {
              setAccountNumber(e.target.value);
              setPage(1);
            }}
            aria-label="Filter by account"
          >
            <option value="ALL">All accounts</option>
            {accounts.map((acc) => (
              <option key={acc.id} value={acc.accountNumber}>
                {formatAccountType(acc.accountType)} ({maskAccountNumber(acc.accountNumber)})
              </option>
            ))}
          </select>

          <select
            className="select select-sm"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as 'ALL' | PaymentStatus);
              setPage(1);
            }}
            aria-label="Filter by payment status"
          >
            <option value="ALL">All statuses</option>
            <option value="COMPLETED">Completed</option>
            <option value="CREATED">Order Created</option>
            <option value="PENDING">Pending</option>
            <option value="FAILED">Failed</option>
            <option value="REFUNDED">Refunded</option>
          </select>

          {currencies.length > 1 ? (
            <select
              className="select select-sm"
              value={currency}
              onChange={(e) => {
                setCurrency(e.target.value);
                setPage(1);
              }}
              aria-label="Filter by currency"
            >
              <option value="ALL">All currencies</option>
              {currencies.map((code) => (
                <option key={code} value={code}>
                  {code}
                </option>
              ))}
            </select>
          ) : null}

          <select
            className="select select-sm"
            value={sortBy}
            onChange={(e) => {
              setSortBy(e.target.value as NonNullable<PaymentQuery['sortBy']>);
              setPage(1);
            }}
            aria-label="Sort payments"
          >
            <option value="date_desc">Newest first</option>
            <option value="date_asc">Oldest first</option>
            <option value="amount_desc">Amount: High to low</option>
            <option value="amount_asc">Amount: Low to high</option>
          </select>

          {hasActiveFilters ? (
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              onClick={resetFilters}
            >
              <X size={14} />
              <span>Clear</span>
            </button>
          ) : null}
        </div>
      </div>

      <section className="card" aria-label="Payment history">
        {result.items.length === 0 ? (
          <EmptyState
            title="No matching payments"
            description="Adjust your search query or status filter to inspect gateway payment records."
            actionLabel="Reset filters"
            onAction={resetFilters}
          />
        ) : (
          <>
            <div className="table-wrap">
              <table
                className={`data-table${
                  preferences.tableDensity === 'compact' ? ' is-compact' : ''
                }`}
              >
                <thead>
                  <tr>
                    <th>Description</th>
                    <th>Razorpay Order ID</th>
                    <th>Account</th>
                    <th>Created</th>
                    <th>Status</th>
                    <th className="table-align-right">Amount</th>
                  </tr>
                </thead>
                <tbody>
                  {result.items.map((payment) => (
                    <tr
                      key={payment.id}
                      tabIndex={0}
                      onClick={() => setSelectedPayment(payment)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          setSelectedPayment(payment);
                        }
                      }}
                    >
                      <td>
                        <div className="ledger-primary">
                          {payment.description || 'Gateway Payment Order'}
                        </div>
                        {payment.razorpayPaymentId ? (
                          <div className="field-hint mono-text">{payment.razorpayPaymentId}</div>
                        ) : null}
                      </td>
                      <td className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
                        {payment.razorpayOrderId || '—'}
                      </td>
                      <td className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
                        {maskAccountNumber(payment.accountNumber)}
                      </td>
                      <td className="tabular-nums" style={{ color: 'var(--color-text-secondary)' }}>
                        {formatDate(payment.createdAt, preferences.dateFormat)}
                      </td>
                      <td>
                        <StatusBadge status={payment.status} />
                      </td>
                      <td className="table-align-right">
                        <span className="amount-debit tabular-nums">
                          {formatCurrency(
                            payment.amount,
                            payment.currency || defaultCurrency,
                            balancesHidden
                          )}
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="mobile-card-list">
              {result.items.map((payment) => (
                <button
                  key={payment.id}
                  type="button"
                  className="mobile-card-item"
                  onClick={() => setSelectedPayment(payment)}
                >
                  <div className="mobile-card-top">
                    <div style={{ minWidth: 0 }}>
                      <div className="ledger-primary truncate">
                        {payment.description || 'Gateway Payment Order'}
                      </div>
                      <div className="field-hint mono-text" style={{ marginTop: 2 }}>
                        {payment.razorpayOrderId || payment.id.slice(0, 12)}
                      </div>
                    </div>
                    <span className="amount-debit tabular-nums">
                      {formatCurrency(
                        payment.amount,
                        payment.currency || defaultCurrency,
                        balancesHidden
                      )}
                    </span>
                  </div>
                  <div className="mobile-card-bottom">
                    <span>
                      {formatDate(payment.createdAt, preferences.dateFormat)} ·{' '}
                      <span className="mono-text">{maskAccountNumber(payment.accountNumber)}</span>
                    </span>
                    <StatusBadge status={payment.status} />
                  </div>
                </button>
              ))}
            </div>

            <Pagination
              page={result.page}
              pageSize={result.pageSize}
              total={result.total}
              totalPages={result.totalPages}
              onPageChange={setPage}
              onPageSizeChange={(nextSize) => {
                setPageSize(nextSize);
                setPage(1);
              }}
            />
          </>
        )}
      </section>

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
            onPaymentUpdated={onPaymentUpdated}
          />
        ) : null}
      </DetailDrawer>
    </>
  );
}
