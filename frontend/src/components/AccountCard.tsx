import { Eye, EyeOff } from 'lucide-react';
import { useState } from 'react';
import type { BankAccount } from '../types/banking';
import { formatAccountType, formatCurrency, maskAccountNumber } from '../utils/formatters';
import { StatusBadge } from './StatusBadge';

interface AccountCardProps {
  account: BankAccount;
  dailyUsed: number;
  balancesHidden: boolean;
  currency?: string;
  selected?: boolean;
  onSelect: (account: BankAccount) => void;
}

export function AccountCard({
  account,
  dailyUsed,
  balancesHidden,
  currency = 'USD',
  selected = false,
  onSelect,
}: AccountCardProps) {
  const [revealNumber, setRevealNumber] = useState(false);
  const limitPct =
    account.dailyTransactionLimit > 0
      ? Math.min(100, Math.round((dailyUsed / account.dailyTransactionLimit) * 100))
      : 0;

  return (
    <div
      className={`account-card${selected ? ' is-selected' : ''}`}
      role="button"
      tabIndex={0}
      onClick={() => onSelect(account)}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onSelect(account);
        }
      }}
      aria-label={`${formatAccountType(account.accountType)} account ${maskAccountNumber(account.accountNumber, false)}`}
    >
      <div className="account-card-top">
        <div>
          <div className="account-type-label">{formatAccountType(account.accountType)}</div>
          <div className="account-number-row">
            <span className="mono-text">
              {maskAccountNumber(account.accountNumber, revealNumber)}
            </span>
            <button
              type="button"
              className="btn-ghost"
              style={{ width: 22, height: 22, padding: 0, display: 'inline-grid', placeItems: 'center', borderRadius: 6 }}
              onClick={(e) => {
                e.stopPropagation();
                setRevealNumber((prev) => !prev);
              }}
              aria-label={revealNumber ? 'Mask account number' : 'Reveal account number'}
              title={revealNumber ? 'Mask account number' : 'Reveal account number'}
            >
              {revealNumber ? <EyeOff size={13} /> : <Eye size={13} />}
            </button>
          </div>
        </div>
        <StatusBadge status={account.status} />
      </div>

      <div>
        <div className="account-balance tabular-nums">
          {formatCurrency(account.balance, currency, balancesHidden)}
        </div>
        <div className="field-hint" style={{ marginTop: 2 }}>
          {currency} balance · Available
        </div>
      </div>

      <div>
        <div
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            fontSize: 'var(--text-xs)',
            color: 'var(--color-text-secondary)',
          }}
        >
          <span>Daily limit</span>
          <span className="tabular-nums">
            {balancesHidden
              ? '••••••'
              : `${formatCurrency(dailyUsed, currency)} / ${formatCurrency(account.dailyTransactionLimit, currency)}`}
          </span>
        </div>
        <div className="limit-progress-track" aria-hidden="true">
          <div className="limit-progress-fill" style={{ width: `${limitPct}%` }} />
        </div>
      </div>
    </div>
  );
}
