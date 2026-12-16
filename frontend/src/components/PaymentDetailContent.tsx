import { AlertTriangle } from 'lucide-react';
import { useEffect, useState } from 'react';
import { bankingApiClient } from '../services/apiClient';
import type { BankPayment, DateDisplayFormat } from '../types/banking';
import { formatCurrency, formatDate, maskAccountNumber } from '../utils/formatters';
import { CopyButton } from './CopyButton';
import { StatusBadge } from './StatusBadge';

interface PaymentDetailContentProps {
  payment: BankPayment;
  balancesHidden: boolean;
  dateFormat: DateDisplayFormat;
  canSettleDemo?: boolean;
  onPaymentUpdated?: () => void;
}

export function PaymentDetailContent({
  payment,
  balancesHidden,
  dateFormat,
  canSettleDemo = false,
  onPaymentUpdated,
}: PaymentDetailContentProps) {
  const [revealAccount, setRevealAccount] = useState(false);
  const [currentPayment, setCurrentPayment] = useState(payment);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    setCurrentPayment(payment);
    setNotice(null);
  }, [payment]);

  const isDemoOrder =
    canSettleDemo &&
    currentPayment.status === 'CREATED' &&
    Boolean(currentPayment.razorpayOrderId?.startsWith('demo_order_'));

  const handleDemoSettle = async (outcome: 'COMPLETED' | 'FAILED') => {
    setBusy(true);
    setNotice(null);
    try {
      const updated = await bankingApiClient.completeDemoPayment(currentPayment.id, outcome);
      setCurrentPayment(updated);
      setNotice(
        updated.status === 'COMPLETED'
          ? 'Demo payment completed and account credited.'
          : 'Demo payment marked as failed.'
      );
      onPaymentUpdated?.();
      window.setTimeout(() => onPaymentUpdated?.(), 1000);
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Unable to update demo payment.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <div>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
          <StatusBadge status={currentPayment.status} />
          <span className="balance-currency">{currentPayment.currency || 'USD'}</span>
        </div>
        <div className="balance-amount tabular-nums" style={{ marginTop: 12 }}>
          {formatCurrency(currentPayment.amount, currentPayment.currency || 'USD', balancesHidden)}
        </div>
        <p className="card-subtitle" style={{ marginTop: 6 }}>
          {currentPayment.description || 'Gateway Payment Order'}
        </p>
      </div>

      {currentPayment.failureReason ? (
        <div className="banner banner--danger" role="alert">
          <div style={{ display: 'flex', alignItems: 'flex-start', gap: 8 }}>
            <AlertTriangle size={16} style={{ flexShrink: 0, marginTop: 2 }} />
            <div>
              <strong style={{ display: 'block', fontSize: 'var(--text-xs)' }}>
                Gateway Failure Reason
              </strong>
              <span>{currentPayment.failureReason}</span>
            </div>
          </div>
        </div>
      ) : null}

      {isDemoOrder ? (
        <div className="banner banner--warning" style={{ display: 'grid', gap: 8 }}>
          <span>Local demo payment order awaiting settlement simulation.</span>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <button
              type="button"
              className="btn btn-primary btn-sm"
              disabled={busy}
              onClick={() => void handleDemoSettle('COMPLETED')}
            >
              {busy ? 'Settling…' : 'Complete Demo Payment'}
            </button>
            <button
              type="button"
              className="btn btn-danger-outline btn-sm"
              disabled={busy}
              onClick={() => void handleDemoSettle('FAILED')}
            >
              Simulate Failure
            </button>
          </div>
        </div>
      ) : null}

      {notice ? (
        <div className="banner banner--info" role="status">
          <span>{notice}</span>
        </div>
      ) : null}

      <div style={{ display: 'flex', justifyContent: 'flex-end' }}>
        <button
          type="button"
          className="btn btn-ghost btn-sm"
          onClick={() => setRevealAccount((prev) => !prev)}
        >
          {revealAccount ? 'Mask account number' : 'Reveal account number'}
        </button>
      </div>

      <dl className="detail-list">
        <div className="detail-row">
          <dt className="detail-key">Linked account</dt>
          <dd className="detail-value mono-text">
            {maskAccountNumber(currentPayment.accountNumber, revealAccount)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Razorpay Order ID</dt>
          <dd className="detail-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <span className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
              {currentPayment.razorpayOrderId || '—'}
            </span>
            {currentPayment.razorpayOrderId ? (
              <CopyButton value={currentPayment.razorpayOrderId} label="Razorpay order ID" />
            ) : null}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Razorpay Payment ID</dt>
          <dd className="detail-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <span className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
              {currentPayment.razorpayPaymentId || 'Awaiting capture'}
            </span>
            {currentPayment.razorpayPaymentId ? (
              <CopyButton value={currentPayment.razorpayPaymentId} label="Razorpay payment ID" />
            ) : null}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Created at</dt>
          <dd className="detail-value tabular-nums">
            {formatDate(currentPayment.createdAt, dateFormat, true)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Updated at</dt>
          <dd className="detail-value tabular-nums">
            {formatDate(currentPayment.updatedAt, dateFormat, true)}
          </dd>
        </div>
        <div className="detail-row">
          <dt className="detail-key">Payment record ID</dt>
          <dd className="detail-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <span className="mono-text" style={{ fontSize: 'var(--text-xs)' }}>
              {currentPayment.id.slice(0, 16)}…
            </span>
            <CopyButton value={currentPayment.id} label="payment ID" />
          </dd>
        </div>
      </dl>
    </>
  );
}
