import { ArrowRight, Eye, EyeOff, Search } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { AccountCard } from '../components/AccountCard';
import { CopyButton } from '../components/CopyButton';
import { DetailDrawer } from '../components/DetailDrawer';
import { EmptyState } from '../components/StateViews';
import { StatusBadge } from '../components/StatusBadge';
import type {
  AccountStatus,
  AccountType,
  AppRoute,
  BankAccount,
  BankTransaction,
  UserPreferences,
} from '../types/banking';
import {
  formatAccountType,
  formatCurrency,
  formatDate,
  maskAccountNumber,
  resolveTransactionDirection,
} from '../utils/formatters';

interface AccountsPageProps {
  accounts: BankAccount[];
  transactions: BankTransaction[];
  balancesHidden: boolean;
  preferences: UserPreferences;
  currency?: string;
  initialSelectedAccount?: string;
  onNavigate: (route: AppRoute, params?: Record<string, string | undefined>) => void;
}

export default function AccountsPage({
  accounts,
  transactions,
  balancesHidden,
  preferences,
  currency = 'USD',
  initialSelectedAccount,
  onNavigate,
}: AccountsPageProps) {
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | AccountStatus>('ALL');
  const [typeFilter, setTypeFilter] = useState<'ALL' | AccountType>('ALL');
  const [selectedAccount, setSelectedAccount] = useState<BankAccount | null>(null);
  const [revealInDrawer, setRevealInDrawer] = useState(false);

  useEffect(() => {
    if (initialSelectedAccount) {
      const found = accounts.find((a) => a.accountNumber === initialSelectedAccount);
      if (found) {
        setSelectedAccount(found);
      }
    }
  }, [initialSelectedAccount, accounts]);

  const ownedSet = useMemo(() => new Set(accounts.map((a) => a.accountNumber)), [accounts]);

  const dailyUsedByAccount = useMemo(() => {
    const latestDateKey =
      transactions.length > 0
        ? [...transactions]
            .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))[0]
            .createdAt.slice(0, 10)
        : '';
    const map = new Map<string, number>();
    if (!latestDateKey) {
      return map;
    }
    for (const tx of transactions) {
      if (
        tx.createdAt.startsWith(latestDateKey) &&
        tx.status !== 'FAILED' &&
        tx.status !== 'FLAGGED'
      ) {
        map.set(
          tx.senderAccountNumber,
          (map.get(tx.senderAccountNumber) ?? 0) + tx.amount
        );
      }
    }
    return map;
  }, [transactions]);

  const filteredAccounts = useMemo(() => {
    const q = search.trim().toLowerCase();
    return accounts.filter((acc) => {
      if (statusFilter !== 'ALL' && acc.status !== statusFilter) {
        return false;
      }
      if (typeFilter !== 'ALL' && acc.accountType !== typeFilter) {
        return false;
      }
      if (q) {
        const hay = `${acc.accountHolderName} ${acc.accountNumber} ${acc.email} ${acc.accountType}`.toLowerCase();
        if (!hay.includes(q)) {
          return false;
        }
      }
      return true;
    });
  }, [accounts, search, statusFilter, typeFilter]);

  const summary = useMemo(() => {
    const total = accounts.reduce((sum, a) => sum + a.balance, 0);
    const active = accounts.filter((a) => a.status === 'ACTIVE');
    const dailyCap = active.reduce((sum, a) => sum + a.dailyTransactionLimit, 0);
    const blockedOrClosed = accounts.length - active.length;
    return { total, activeCount: active.length, dailyCap, blockedOrClosed };
  }, [accounts]);

  const accountRecentTx = useMemo(() => {
    if (!selectedAccount) {
      return [];
    }
    return transactions
      .filter(
        (tx) =>
          tx.senderAccountNumber === selectedAccount.accountNumber ||
          tx.receiverAccountNumber === selectedAccount.accountNumber
      )
      .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))
      .slice(0, 4);
  }, [selectedAccount, transactions]);

  const resetFilters = () => {
    setSearch('');
    setStatusFilter('ALL');
    setTypeFilter('ALL');
  };

  return (
    <>
      <section className="stats-strip" aria-label="Account portfolio totals">
        <div className="stat-tile">
          <div className="stat-tile-label">Total balance</div>
          <div className="stat-tile-value tabular-nums">
            {formatCurrency(summary.total, currency, balancesHidden)}
          </div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Active accounts</div>
          <div className="stat-tile-value tabular-nums">{summary.activeCount}</div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Blocked / closed</div>
          <div className="stat-tile-value tabular-nums">{summary.blockedOrClosed}</div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Active daily capacity</div>
          <div className="stat-tile-value tabular-nums">
            {formatCurrency(summary.dailyCap, currency, balancesHidden)}
          </div>
        </div>
      </section>

      <div className="filter-toolbar" role="region" aria-label="Filter accounts">
        <div className="filter-search-wrap">
          <Search size={16} className="filter-search-icon" aria-hidden="true" />
          <input
            type="search"
            className="input input-sm"
            placeholder="Search by account number, holder, or email..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            aria-label="Search accounts"
          />
        </div>

        <div className="filter-select-group">
          <select
            className="select select-sm"
            value={typeFilter}
            onChange={(e) => setTypeFilter(e.target.value as 'ALL' | AccountType)}
            aria-label="Filter by account type"
          >
            <option value="ALL">All types</option>
            <option value="CURRENT">Current</option>
            <option value="SAVINGS">Savings</option>
            <option value="FIXED_DEPOSIT">Fixed Deposit</option>
          </select>

          <select
            className="select select-sm"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as 'ALL' | AccountStatus)}
            aria-label="Filter by account status"
          >
            <option value="ALL">All statuses</option>
            <option value="ACTIVE">Active</option>
            <option value="BLOCKED">Blocked</option>
            <option value="CLOSED">Closed</option>
          </select>
        </div>
      </div>

      {filteredAccounts.length === 0 ? (
        <div className="card">
          <EmptyState
            title="No matching accounts"
            description="Adjust your search term or status filters to view accounts."
            actionLabel="Clear filters"
            onAction={resetFilters}
          />
        </div>
      ) : (
        <section className="accounts-grid" aria-label="Account list">
          {filteredAccounts.map((account) => (
            <AccountCard
              key={account.id}
              account={account}
              dailyUsed={dailyUsedByAccount.get(account.accountNumber) ?? 0}
              balancesHidden={balancesHidden}
              currency={currency}
              selected={selectedAccount?.id === account.id}
              onSelect={(acc) => {
                setRevealInDrawer(false);
                setSelectedAccount(acc);
              }}
            />
          ))}
        </section>
      )}

      <DetailDrawer
        open={selectedAccount !== null}
        title={selectedAccount ? `${formatAccountType(selectedAccount.accountType)} Account` : 'Account'}
        subtitle="account_db.accounts record"
        onClose={() => setSelectedAccount(null)}
      >
        {selectedAccount ? (
          <>
            <div>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
                <StatusBadge status={selectedAccount.status} />
                <button
                  type="button"
                  className="btn btn-ghost btn-sm"
                  onClick={() => setRevealInDrawer((prev) => !prev)}
                >
                  {revealInDrawer ? <EyeOff size={14} /> : <Eye size={14} />}
                  <span>{revealInDrawer ? 'Mask number' : 'Reveal number'}</span>
                </button>
              </div>
              <div className="balance-amount tabular-nums" style={{ marginTop: 12 }}>
                {formatCurrency(selectedAccount.balance, currency, balancesHidden)}
              </div>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 6,
                  marginTop: 6,
                }}
              >
                <span className="mono-text" style={{ fontSize: 'var(--text-sm)', color: 'var(--color-text-secondary)' }}>
                  {maskAccountNumber(selectedAccount.accountNumber, revealInDrawer)}
                </span>
                <CopyButton value={selectedAccount.accountNumber} label="account number" />
              </div>
            </div>

            {selectedAccount.status === 'BLOCKED' ? (
              <div className="banner banner--danger">
                <span>
                  This account is currently BLOCKED and cannot initiate outgoing transfers.
                </span>
              </div>
            ) : null}

            <dl className="detail-list">
              <div className="detail-row">
                <dt className="detail-key">Account holder</dt>
                <dd className="detail-value">{selectedAccount.accountHolderName}</dd>
              </div>
              <div className="detail-row">
                <dt className="detail-key">Email</dt>
                <dd className="detail-value">{selectedAccount.email}</dd>
              </div>
              <div className="detail-row">
                <dt className="detail-key">Phone</dt>
                <dd className="detail-value">{selectedAccount.phone}</dd>
              </div>
              <div className="detail-row">
                <dt className="detail-key">Account type</dt>
                <dd className="detail-value">{formatAccountType(selectedAccount.accountType)}</dd>
              </div>
              <div className="detail-row">
                <dt className="detail-key">Daily transaction limit</dt>
                <dd className="detail-value tabular-nums">
                  {formatCurrency(selectedAccount.dailyTransactionLimit, currency, balancesHidden)}
                </dd>
              </div>
              <div className="detail-row">
                <dt className="detail-key">Opened</dt>
                <dd className="detail-value tabular-nums">
                  {formatDate(selectedAccount.createdAt, preferences.dateFormat)}
                </dd>
              </div>
              <div className="detail-row">
                <dt className="detail-key">Account ID</dt>
                <dd className="detail-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                  <span className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
                    {selectedAccount.id.slice(0, 16)}…
                  </span>
                  <CopyButton value={selectedAccount.id} label="account ID" />
                </dd>
              </div>
            </dl>

            <div>
              <div className="card-header" style={{ marginBottom: 'var(--space-2)' }}>
                <h3 style={{ fontSize: 'var(--text-h3)', fontWeight: 600 }}>Recent account activity</h3>
                <button
                  type="button"
                  className="btn btn-ghost btn-sm"
                  onClick={() => {
                    const num = selectedAccount.accountNumber;
                    setSelectedAccount(null);
                    onNavigate('transactions', { account: num });
                  }}
                >
                  <span>Full history</span>
                  <ArrowRight size={14} />
                </button>
              </div>

              {accountRecentTx.length === 0 ? (
                <p className="field-hint">No transactions recorded for this account yet.</p>
              ) : (
                <div className="ledger-list">
                  {accountRecentTx.map((tx) => {
                    const dir = resolveTransactionDirection(
                      tx,
                      ownedSet,
                      selectedAccount.accountNumber
                    );
                    const isCredit = dir === 'CREDIT';
                    return (
                      <div key={tx.id} className="ledger-row" style={{ paddingLeft: 0, paddingRight: 0 }}>
                        <div style={{ minWidth: 0 }}>
                          <div className="ledger-primary truncate">
                            {tx.description || 'Account Transfer'}
                          </div>
                          <div className="ledger-secondary">
                            <span>{formatDate(tx.createdAt, preferences.dateFormat)}</span>
                            <StatusBadge status={tx.status} />
                          </div>
                        </div>
                        <span className={`tabular-nums ${isCredit ? 'amount-credit' : 'amount-debit'}`}>
                          {balancesHidden
                            ? '••••••'
                            : `${isCredit ? '+' : '-'}${formatCurrency(tx.amount, currency)}`}
                        </span>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          </>
        ) : null}
      </DetailDrawer>
    </>
  );
}
