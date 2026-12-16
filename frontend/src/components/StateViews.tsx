import { AlertCircle, Inbox, RefreshCw } from 'lucide-react';

interface EmptyStateProps {
  title: string;
  description: string;
  actionLabel?: string;
  onAction?: () => void;
}

export function EmptyState({ title, description, actionLabel, onAction }: EmptyStateProps) {
  return (
    <div className="empty-state">
      <div className="empty-icon-wrap" aria-hidden="true">
        <Inbox size={22} />
      </div>
      <div>
        <h3 style={{ fontSize: 'var(--text-h3)', fontWeight: 600 }}>{title}</h3>
        <p className="card-subtitle" style={{ marginTop: 4, maxWidth: 360 }}>
          {description}
        </p>
      </div>
      {actionLabel && onAction ? (
        <button type="button" className="btn btn-secondary btn-sm" onClick={onAction}>
          {actionLabel}
        </button>
      ) : null}
    </div>
  );
}

interface ErrorStateProps {
  message: string;
  onRetry?: () => void;
  secondaryActionLabel?: string;
  onSecondaryAction?: () => void;
}

export function ErrorState({
  message,
  onRetry,
  secondaryActionLabel,
  onSecondaryAction,
}: ErrorStateProps) {
  return (
    <div className="card card-padded">
      <div className="empty-state">
        <div
          className="empty-icon-wrap"
          style={{
            backgroundColor: 'var(--status-danger-bg)',
            color: 'var(--status-danger-text)',
          }}
          aria-hidden="true"
        >
          <AlertCircle size={22} />
        </div>
        <div>
          <h3 style={{ fontSize: 'var(--text-h3)', fontWeight: 600 }}>Unable to load data</h3>
          <p className="card-subtitle" style={{ marginTop: 4, maxWidth: 460 }}>
            {message}
          </p>
        </div>
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 'var(--space-2)', justifyContent: 'center' }}>
          {onRetry ? (
            <button type="button" className="btn btn-primary btn-sm" onClick={onRetry}>
              <RefreshCw size={14} />
              <span>Try again</span>
            </button>
          ) : null}
          {secondaryActionLabel && onSecondaryAction ? (
            <button type="button" className="btn btn-secondary btn-sm" onClick={onSecondaryAction}>
              {secondaryActionLabel}
            </button>
          ) : null}
        </div>
      </div>
    </div>
  );
}

export function PageSkeleton() {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-5)' }} aria-busy="true" aria-label="Loading view">
      <div className="card card-padded" style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-4)' }}>
        <div className="skeleton-block" style={{ width: '180px', height: 16 }} />
        <div className="skeleton-block" style={{ width: '260px', height: 38 }} />
        <div className="skeleton-block" style={{ width: '100%', height: 14 }} />
      </div>
      <div className="accounts-grid">
        {[1, 2, 3].map((item) => (
          <div key={item} className="card card-padded" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <div className="skeleton-block" style={{ width: '50%', height: 16 }} />
            <div className="skeleton-block" style={{ width: '75%', height: 28 }} />
            <div className="skeleton-block" style={{ width: '100%', height: 8 }} />
          </div>
        ))}
      </div>
    </div>
  );
}
