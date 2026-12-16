import type { AccountStatus, PaymentStatus, TransactionStatus } from '../types/banking';
import { getStatusMeta } from '../utils/formatters';

interface StatusBadgeProps {
  status: AccountStatus | TransactionStatus | PaymentStatus;
}

export function StatusBadge({ status }: StatusBadgeProps) {
  const meta = getStatusMeta(status);
  return <span className={`status-badge status-badge--${meta.tone}`}>{meta.label}</span>;
}
