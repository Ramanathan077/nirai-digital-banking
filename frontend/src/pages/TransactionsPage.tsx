import { ArrowDownLeft, ArrowUpRight, Repeat, Search, ShieldAlert, X } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { DetailDrawer } from '../components/DetailDrawer';
import { Pagination } from '../components/Pagination';
import { EmptyState } from '../components/StateViews';
import { StatusBadge } from '../components/StatusBadge';
import { TransactionDetailContent } from '../components/TransactionDetailContent';
import { queryTransactions } from '../services/bankingRepository';
import type {
  BankAccount,
  BankTransaction,
  TransactionQuery,
  TransactionStatus,
  TransactionType,
  UserPreferences,
} from '../types/banking';
import {
  formatAccountType,
  formatCurrency,
  formatDate,
  formatTransactionType,
  maskAccountNumber,
  resolveTransactionDirection,
} from '../utils/formatters';

interface TransactionsPageProps {
  accounts: BankAccount[];
  transactions: BankTransaction[];
  balancesHidden: boolean;
  preferences: UserPreferences;
  currency?: string;
  canVerifyOtp?: boolean;
  onTransactionUpdated?: () => void;
  initialSearch?: string;
  initialAccount?: string;
}

export default function TransactionsPage({
  accounts,
  transactions,
  balancesHidden,
  preferences,
  currency = 'USD',
  canVerifyOtp = false,
  onTransactionUpdated,
  initialSearch = '',
  initialAccount = 'ALL',
}: TransactionsPageProps) {
  const [search, setSearch] = useState(initialSearch);
  const [accountNumber, setAccountNumber] = useState(initialAccount || 'ALL');
  const [direction, setDirection] = useState<'ALL' | 'CREDIT' | 'DEBIT'>('ALL');
  const [type, setType] = useState<'ALL' | TransactionType>('ALL');
  const [status, setStatus] = useState<'ALL' | TransactionStatus>('ALL');
  const [sortBy, setSortBy] = useState<NonNullable<TransactionQuery['sortBy']>>('date_desc');
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState<number>(preferences.defaultPageSize);
  const [selectedTx, setSelectedTx] = useState<BankTransaction | null>(null);

  useEffect(() => {
    if (initialSearch) {
      setSearch(initialSearch);
      setPage(1);
    }
  }, [initialSearch]);

  useEffect(() => {
    if (initialAccount) {
      setAccountNumber(initialAccount);
      setPage(1);
    }
  }, [initialAccount]);

  const ownedSet = useMemo(() => new Set(accounts.map((a) => a.accountNumber)), [accounts]);

  const result = useMemo(
    () =>
      queryTransactions(transactions, accounts, {
        search,
        accountNumber,
        direction,
        type,
        status,
        sortBy,
        page,
        pageSize,
      }),
    [transactions, accounts, search, accountNumber, direction, type, status, sortBy, page, pageSize]
  );

  const hasActiveFilters =
    search.trim() !== '' ||
    accountNumber !== 'ALL' ||
    direction !== 'ALL' ||
    type !== 'ALL' ||
    status !== 'ALL';

  const resetFilters = () => {
    setSearch('');
    setAccountNumber('ALL');
    setDirection('ALL');
    setType('ALL');
    setStatus('ALL');
    setSortBy('date_desc');
    setPage(1);
  };

  return (
    <>
      <div className="filter-toolbar" role="region" aria-label="Transaction filters">
        <div className="filter-search-wrap">
          <Search size={16} className="filter-search-icon" aria-hidden="true" />
          <input
            type="search"
            className="input input-sm"
            placeholder="Search description, ref, or account..."
            value={search}
            onChange={(e) => {
              setSearch(e.target.value);
              setPage(1);
            }}
            aria-label="Search transactions"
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
            value={direction}
            onChange={(e) => {
              setDirection(e.target.value as 'ALL' | 'CREDIT' | 'DEBIT');
              setPage(1);
            }}
            aria-label="Filter by credit or debit"
          >
            <option value="ALL">Credit &amp; Debit</option>
            <option value="CREDIT">Credits only</option>
            <option value="DEBIT">Debits only</option>
          </select>

          <select
            className="select select-sm"
            value={type}
            onChange={(e) => {
              setType(e.target.value as 'ALL' | TransactionType);
              setPage(1);
            }}
            aria-label="Filter by transaction type"
          >
            <option value="ALL">All types</option>
            <option value="TRANSFER">Transfer</option>
            <option value="PAYMENT">Payment</option>
            <option value="DEPOSIT">Deposit</option>
            <option value="WITHDRAWAL">Withdrawal</option>
          </select>

          <select
            className="select select-sm"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as 'ALL' | TransactionStatus);
              setPage(1);
            }}
            aria-label="Filter by transaction status"
          >
            <option value="ALL">All statuses</option>
            <option value="COMPLETED">Completed</option>
            <option value="PENDING_VERIFICATION">OTP Required</option>
            <option value="PROCESSING">Processing</option>
            <option value="PENDING">Pending</option>
            <option value="FLAGGED">Flagged</option>
            <option value="FAILED">Failed</option>
          </select>

          <select
            className="select select-sm"
            value={sortBy}
            onChange={(e) => {
              setSortBy(e.target.value as NonNullable<TransactionQuery['sortBy']>);
              setPage(1);
            }}
            aria-label="Sort transactions"
          >
            <option value="date_desc">Newest first</option>
            <option value="date_asc">Oldest first</option>
            <option value="amount_desc">Amount: High to low</option>
            <option value="amount_asc">Amount: Low to high</option>
            <option value="status">Status (A–Z)</option>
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

      <section className="card" aria-label="Transaction history">
        {result.items.length === 0 ? (
          <EmptyState
            title="No matching transactions"
            description="Try adjusting your search query or clearing one of the active filters."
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
                    <th>Type</th>
                    <th>Counterparty</th>
                    <th>Date</th>
                    <th>Status</th>
                    <th className="table-align-right">Amount</th>
                  </tr>
                </thead>
                <tbody>
                  {result.items.map((tx) => {
                    const dir = resolveTransactionDirection(
                      tx,
                      ownedSet,
                      accountNumber !== 'ALL' ? accountNumber : undefined
                    );
                    const isCredit = dir === 'CREDIT';
                    const isInternal = dir === 'INTERNAL';
                    const isAlert = tx.status === 'FLAGGED' || tx.status === 'FAILED';
                    const counterparty = isCredit
                      ? tx.senderAccountNumber
                      : tx.receiverAccountNumber;

                    return (
                      <tr
                        key={tx.id}
                        tabIndex={0}
                        onClick={() => setSelectedTx(tx)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' || e.key === ' ') {
                            e.preventDefault();
                            setSelectedTx(tx);
                          }
                        }}
                      >
                        <td>
                          <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                            <div
                              className={`ledger-icon${
                                isAlert
                                  ? ' ledger-icon--flagged'
                                  : isCredit
                                    ? ' ledger-icon--credit'
                                    : ''
                              }`}
                              style={{ width: 32, height: 32 }}
                              aria-hidden="true"
                            >
                              {isAlert ? (
                                <ShieldAlert size={15} />
                              ) : isInternal ? (
                                <Repeat size={14} />
                              ) : isCredit ? (
                                <ArrowDownLeft size={15} />
                              ) : (
                                <ArrowUpRight size={15} />
                              )}
                            </div>
                            <div style={{ minWidth: 0 }}>
                              <div className="ledger-primary">
                                {tx.description || formatTransactionType(tx.type)}
                              </div>
                              <div className="field-hint">
                                {isCredit ? 'Credit' : isInternal ? 'Internal transfer' : 'Debit'}
                              </div>
                            </div>
                          </div>
                        </td>
                        <td>{formatTransactionType(tx.type)}</td>
                        <td className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
                          {maskAccountNumber(counterparty)}
                        </td>
                        <td className="tabular-nums" style={{ color: 'var(--color-text-secondary)' }}>
                          {formatDate(tx.createdAt, preferences.dateFormat)}
                        </td>
                        <td>
                          <StatusBadge status={tx.status} />
                        </td>
                        <td className="table-align-right">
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
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            <div className="mobile-card-list">
              {result.items.map((tx) => {
                const dir = resolveTransactionDirection(
                  tx,
                  ownedSet,
                  accountNumber !== 'ALL' ? accountNumber : undefined
                );
                const isCredit = dir === 'CREDIT';
                const isInternal = dir === 'INTERNAL';
                const counterparty = isCredit
                  ? tx.senderAccountNumber
                  : tx.receiverAccountNumber;

                return (
                  <button
                    key={tx.id}
                    type="button"
                    className="mobile-card-item"
                    onClick={() => setSelectedTx(tx)}
                  >
                    <div className="mobile-card-top">
                      <div style={{ minWidth: 0 }}>
                        <div className="ledger-primary truncate">
                          {tx.description || formatTransactionType(tx.type)}
                        </div>
                        <div className="field-hint" style={{ marginTop: 2 }}>
                          {formatTransactionType(tx.type)} · {isCredit ? 'Credit' : isInternal ? 'Internal' : 'Debit'}
                        </div>
                      </div>
                      <span
                        className={`tabular-nums ${isCredit ? 'amount-credit' : 'amount-debit'}`}
                      >
                        {balancesHidden
                          ? '••••••'
                          : `${isCredit ? '+' : isInternal ? '' : '-'}${formatCurrency(
                              tx.amount,
                              currency
                            )}`}
                      </span>
                    </div>
                    <div className="mobile-card-bottom">
                      <span>
                        {formatDate(tx.createdAt, preferences.dateFormat)} ·{' '}
                        <span className="mono-text">{maskAccountNumber(counterparty)}</span>
                      </span>
                      <StatusBadge status={tx.status} />
                    </div>
                  </button>
                );
              })}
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
            selectedAccountNumber={accountNumber !== 'ALL' ? accountNumber : undefined}
          />
        ) : null}
      </DetailDrawer>
    </>
  );
}
