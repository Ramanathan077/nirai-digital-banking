import { AlertTriangle } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { bankingApiClient } from '../services/apiClient';
import type { BankAccount, BankTransaction, DateDisplayFormat } from '../types/banking';
import {
  formatCurrency,
  formatDate,
  formatTransactionType,
  maskAccountNumber,
  resolveTransactionDirection,
} from '../utils/formatters';
import { CopyButton } from './CopyButton';
import { StatusBadge } from './StatusBadge';

interface TransactionDetailContentProps {
  transaction: BankTransaction;
  accounts: BankAccount[];
  balancesHidden: boolean;
  dateFormat: DateDisplayFormat;
  currency?: string;
  canVerifyOtp?: boolean;
  onTransactionUpdated?: () => void;
  selectedAccountNumber?: string;
}

export function TransactionDetailContent({
  transaction,
  accounts,
  balancesHidden,
  dateFormat,
  currency = 'USD',
  canVerifyOtp = false,
  onTransactionUpdated,
  selectedAccountNumber,
}: TransactionDetailContentProps) {
  const [revealAccounts, setRevealAccounts] = useState(false);
  const [otp, setOtp] = useState('');
  const [otpBusy, setOtpBusy] = useState(false);
  const [otpMessage, setOtpMessage] = useState<string | null>(null);
  const [otpError, setOtpError] = useState(false);
  const [latestOtpHint, setLatestOtpHint] = useState<string | null>(null);
  const [currentStatus, setCurrentStatus] = useState(transaction.status);
  const [currentFailureReason, setCurrentFailureReason] = useState(transaction.failureReason);
  const ownedSet = new Set(accounts.map((a) => a.accountNumber));
  const direction = resolveTransactionDirection(transaction, ownedSet, selectedAccountNumber);
  const prefix = direction === 'CREDIT' ? '+' : direction === 'DEBIT' ? '-' : '';

  useEffect(() => {
    setCurrentStatus(transaction.status);
    setCurrentFailureReason(transaction.failureReason);
    setOtpMessage(null);
    setOtpError(false);
    setLatestOtpHint(null);
  }, [transaction.id, transaction.status, transaction.failureReason]);

  useEffect(() => {
    if (!canVerifyOtp || currentStatus !== 'PENDING_VERIFICATION') return;
    const controller = new AbortController();
    bankingApiClient
      .getNotificationsForAccount(transaction.senderAccountNumber, controller.signal)
      .then((items) => {
        const otpNotice = items.find((n) => n.category === 'OTP_VERIFICATION' && n.otp);
        if (otpNotice?.otp) {
          setLatestOtpHint(otpNotice.otp);
        }
      })
      .catch(() => {
        // Notification service lookup is best-effort
      });
    return () => controller.abort();
  }, [canVerifyOtp, currentStatus, transaction.senderAccountNumber]);

  const handleVerifyOtp = async (event: FormEvent) => {
    event.preventDefault();
    setOtpBusy(true);
    setOtpMessage(null);
    setOtpError(false);
    try {
      const updated = await bankingApiClient.verifyTransactionOtp(transaction.id, otp);
      setCurrentStatus(updated.status);
      setCurrentFailureReason(updated.failureReason);
      setOtpMessage(
        updated.status === 'COMPLETED'
          ? 'OTP verified. Transfer completed.'
          : `Verification result: ${updated.status}${updated.failureReason ? ` — ${updated.failureReason}` : ''}`
      );
      setOtpError(updated.status !== 'COMPLETED');
      onTransactionUpdated?.();
    } catch (err) {
      setOtpError(true);
      setOtpMessage(err instanceof Error ? err.message : 'Unable to verify OTP.');
    } finally {
      setOtpBusy(false);
    }
  };

  return (
    <>
      <div>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
          <StatusBadge status={currentStatus} />
          <span className="field-hint">{formatTransactionType(transaction.type)}</span>
        </div>
        <div
          className="balance-amount tabular-nums"
          style={{
            marginTop: 12,
            color: direction === 'CREDIT' ? 'var(--color-deep-green)' : 'var(--color-text-primary)',
          }}
        >
          {balancesHidden ? '••••••' : `${prefix}${formatCurrency(transaction.amount, currency)}`}
        </div>
        <p className="card-subtitle" style={{ marginTop: 6 }}>
          {transaction.description || 'Account Transfer'}
        </p>
      </div>

      {currentFailureReason ? (
        <div className="banner banner--danger" role="alert">
          <div style={{ display: 'flex', alignItems: 'flex-start', gap: 8 }}>
            <AlertTriangle size={16} style={{ flexShrink: 0, marginTop: 2 }} />
            <div>
              <strong style={{ display: 'block', fontSize: 'var(--text-xs)' }}>
                Saga / Verification Notice
              </strong>
              <span>{currentFailureReason}</span>
            </div>
          </div>
        </div>
      ) : null}

      {currentStatus === 'PENDING_VERIFICATION' ? (
        <div className="banner banner--warning" style={{ display: 'grid', gap: 10 }}>
          <span>
            Flagged by Fraud Detection checks for step-up 6-digit OTP verification (5-minute Redis TTL).
            {latestOtpHint ? (
              <>
                {' '}Notification OTP: <strong className="mono-text">{latestOtpHint}</strong>
              </>
            ) : null}
          </span>
          {canVerifyOtp ? (
            <form onSubmit={handleVerifyOtp} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              <input
                type="text"
                inputMode="numeric"
                pattern="\d{6}"
                maxLength={6}
                required
                className="input input-sm mono-text"
                placeholder="6-digit OTP"
                aria-label="Step-up verification OTP"
                value={otp}
                onChange={(e) => setOtp(e.target.value)}
                style={{ maxWidth: 150 }}
              />
              <button type="submit" className="btn btn-primary btn-sm" disabled={otpBusy}>
                {otpBusy ? 'Verifying…' : 'Verify OTP'}
              </button>
            </form>
          ) : null}
        </div>
      ) : null}

      {otpMessage ? (
        <div className={`banner ${otpError ? 'banner--danger' : 'banner--success'}`} role="status">
          <span>{otpMessage}</span>
        </div>
      ) : null}

      <div style={{ display: 'flex', justifyContent: 'flex-end' }}>
        <button
          type="button"
          className="btn btn-ghost btn-sm"
          onClick={() => setRevealAccounts((prev) => !prev)}
        >
          {revealAccounts ? 'Mask account numbers' : 'Reveal account numbers'}
        </button>
      </div>

      <dl className="detail-list">
        <div className="detail-row">
          <dt className="detail-key">Sender account</dt>
          <dd className="detail-value mono-text">
            {maskAccountNumber(transaction.senderAccountNumber, revealAccounts)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Receiver account</dt>
          <dd className="detail-value mono-text">
            {maskAccountNumber(transaction.receiverAccountNumber, revealAccounts)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Created at</dt>
          <dd className="detail-value tabular-nums">
            {formatDate(transaction.createdAt, dateFormat, true)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Completed at</dt>
          <dd className="detail-value tabular-nums">
            {formatDate(transaction.completedAt, dateFormat, true)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Reference</dt>
          <dd className="detail-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <span className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
              {transaction.referenceNumber ? `${transaction.referenceNumber.slice(0, 14)}…` : '—'}
            </span>
            {transaction.referenceNumber ? (
              <CopyButton value={transaction.referenceNumber} label="reference number" />
            ) : null}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Transaction ID</dt>
          <dd className="detail-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <span className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
              {transaction.id.slice(0, 16)}…
            </span>
            <CopyButton value={transaction.id} label="transaction ID" />
          </dd>
        </div>
      </dl>
    </>
  );
}
