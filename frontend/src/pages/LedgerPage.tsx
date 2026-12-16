import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  FlaskConical,
  GitCompare,
  Play,
  RefreshCw,
  Scale,
  ShieldCheck,
  Wrench,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { EmptyState } from '../components/StateViews';
import { bankingApiClient, type SandboxRecipient } from '../services/apiClient';
import type {
  BankAccount,
  DoubleSpendReport,
  IdempotencyStormReport,
  LedgerEntryRow,
  OutboxOverview,
  OutboxRecoveryReport,
  OutboxServiceSummary,
  ProofLabAttempt,
  ReconciliationReport,
  TrialBalanceSummary,
  UserPreferences,
} from '../types/banking';
import { formatCurrency, formatDate } from '../utils/formatters';

type LedgerTab = 'ledger' | 'reconciliation' | 'proof-lab';
const INITIAL_VISIBLE_ENTRIES = 40;

interface LedgerPageProps {
  accounts: BankAccount[];
  balancesHidden: boolean;
  preferences: UserPreferences;
  currency?: string;
  isLiveApi: boolean;
  onLedgerMutated: () => void;
  onConnectLiveApi: () => void;
}

function statusTone(status: string): 'success' | 'warning' | 'danger' | 'info' | 'neutral' {
  const s = status.toUpperCase();
  if (s === 'MATCHED' || s === 'SENT' || s === 'COMPLETED' || s === 'CREDIT') return 'success';
  if (s === 'REPAIRED' || s === 'IN_CLEARING') return 'info';
  if (s === 'PENDING' || s === 'PENDING_HOLD' || s.startsWith('MISSING')) return 'warning';
  if (s === 'FAILED' || s === 'FLAGGED' || s === 'DEBIT') return s === 'DEBIT' ? 'neutral' : 'danger';
  return 'neutral';
}

function OutboxCard({
  title,
  summary,
  formatTimestamp,
}: {
  title: string;
  summary: OutboxServiceSummary | undefined;
  formatTimestamp: (val: string) => string;
}) {
  if (!summary) {
    return (
      <div className="card card-padded">
        <h3 className="card-title">{title}</h3>
        <p className="card-subtitle">Waiting for outbox telemetry…</p>
      </div>
    );
  }

  return (
    <div className="card card-padded">
      <div className="card-header">
        <div>
          <h3 className="card-title">{title}</h3>
          <p className="card-subtitle">Transactional `outbox_events` relay state</p>
        </div>
        <span className={`status-badge status-badge--${summary.failedCount > 0 ? 'danger' : summary.pendingCount > 0 ? 'warning' : 'success'}`}>
          {summary.failedCount > 0 ? `${summary.failedCount} failed` : summary.pendingCount > 0 ? `${summary.pendingCount} pending` : 'Relay Healthy'}
        </span>
      </div>

      {summary.error ? (
        <div className="banner banner--warning">{summary.error}</div>
      ) : (
        <>
          <div style={{ display: 'flex', gap: '16px', flexWrap: 'wrap', marginBottom: '14px', fontSize: '0.875rem' }}>
            <span><strong>Sent:</strong> {summary.sentCount}</span>
            <span><strong>Pending:</strong> {summary.pendingCount}</span>
            <span><strong>Failed:</strong> {summary.failedCount}</span>
            <span><strong>Total:</strong> {summary.totalCount}</span>
          </div>

          {summary.recentEvents?.length ? (
            <div className="ledger-list">
              {summary.recentEvents.slice(0, 6).map((ev) => (
                <div key={ev.id} className="ledger-row" style={{ cursor: 'default' }}>
                  <div className="ledger-row-left">
                    <div className="ledger-primary" style={{ fontSize: '0.8125rem' }}>
                      {ev.topic} <span style={{ color: 'var(--color-text-secondary)' }}>({ev.eventKey})</span>
                    </div>
                    <div className="ledger-secondary">
                      <span>Attempts: {ev.attempts}</span>
                      {ev.lastError ? <span>Error: {ev.lastError}</span> : null}
                      {ev.createdAt ? <span>{formatTimestamp(ev.createdAt)}</span> : null}
                    </div>
                  </div>
                  <div className="ledger-row-right">
                    <span className={`status-badge status-badge--${statusTone(ev.status)}`}>{ev.status}</span>
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <p className="card-subtitle">No outbox events recorded yet.</p>
          )}
        </>
      )}
    </div>
  );
}

function ProofLabAttemptsCard({
  title,
  subtitle,
  passed,
  passLabel,
  metrics,
  attempts,
  showKeyColumn,
}: {
  title: string;
  subtitle: string;
  passed: boolean;
  passLabel: string;
  metrics: Array<{ label: string; value: string | number }>;
  attempts: ProofLabAttempt[];
  showKeyColumn: boolean;
}) {
  return (
    <div className="card card-padded">
      <div className="card-header">
        <div>
          <h3 className="card-title">{title}</h3>
          <p className="card-subtitle">{subtitle}</p>
        </div>
        <span className={`status-badge status-badge--${passed ? 'success' : 'danger'}`}>
          {passed ? passLabel : 'FAIL'}
        </span>
      </div>
      <div style={{ display: 'flex', gap: '18px', flexWrap: 'wrap', marginBottom: '12px', fontSize: '0.875rem' }}>
        {metrics.map((m) => (
          <span key={m.label}>
            <strong>{m.label}:</strong> {m.value}
          </span>
        ))}
      </div>
      <div className="table-wrap">
        <table className="data-table is-compact">
          <thead>
            <tr>
              <th>Thread</th>
              <th>HTTP</th>
              <th>{showKeyColumn ? 'Shared Key' : 'Outcome'}</th>
              <th>{showKeyColumn ? 'Transaction ID' : 'Tx / Error'}</th>
              <th className="table-align-right">Latency</th>
            </tr>
          </thead>
          <tbody>
            {attempts.map((a) => (
              <tr key={a.thread} style={{ cursor: 'default' }}>
                <td>#{a.thread}</td>
                <td>{a.httpStatus}</td>
                <td>
                  {showKeyColumn ? (
                    <span style={{ fontFamily: 'monospace', fontSize: '0.75rem' }}>{a.idempotencyKey}</span>
                  ) : (
                    <span className={`status-badge status-badge--${a.accepted ? 'success' : 'warning'}`}>
                      {a.accepted ? 'ACCEPTED' : 'BLOCKED'}
                    </span>
                  )}
                </td>
                <td style={{ fontFamily: 'monospace', fontSize: '0.75rem' }}>
                  {a.transactionId || a.error || '—'}
                </td>
                <td className="table-align-right">{a.latencyMs} ms</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

export default function LedgerPage({
  accounts,
  balancesHidden,
  preferences,
  currency = 'INR',
  isLiveApi,
  onLedgerMutated,
  onConnectLiveApi,
}: LedgerPageProps) {
  const [activeTab, setActiveTab] = useState<LedgerTab>('ledger');
  const [loading, setLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [actionMsg, setActionMsg] = useState<string | null>(null);

  const [trialBalance, setTrialBalance] = useState<TrialBalanceSummary | null>(null);
  const [entries, setEntries] = useState<LedgerEntryRow[]>([]);
  const [entriesLoaded, setEntriesLoaded] = useState(false);
  const [showAllEntries, setShowAllEntries] = useState(false);
  const [entryFilter, setEntryFilter] = useState<'ALL' | 'DEBIT' | 'CREDIT'>('ALL');
  const [entrySearch, setEntrySearch] = useState('');

  const [reconciliation, setReconciliation] = useState<ReconciliationReport | null>(null);
  const [outbox, setOutbox] = useState<OutboxOverview | null>(null);
  const [repairBusy, setRepairBusy] = useState(false);

  const [sandboxRecipients, setSandboxRecipients] = useState<SandboxRecipient[]>([]);
  const [recipientsLoaded, setRecipientsLoaded] = useState(false);
  const [labSender, setLabSender] = useState(() => accounts[0]?.accountNumber ?? '');
  const [labReceiver, setLabReceiver] = useState(() => accounts[1]?.accountNumber ?? '');
  const [labConcurrency, setLabConcurrency] = useState(6);
  const [stormAmount, setStormAmount] = useState('10');
  const [labBusy, setLabBusy] = useState<null | 'double-spend' | 'idempotency' | 'outbox'>(null);

  const [doubleSpendResult, setDoubleSpendResult] = useState<DoubleSpendReport | null>(null);
  const [stormResult, setStormResult] = useState<IdempotencyStormReport | null>(null);
  const [outboxResult, setOutboxResult] = useState<OutboxRecoveryReport | null>(null);

  useEffect(() => {
    if (accounts.length > 0 && !accounts.some((a) => a.accountNumber === labSender)) {
      setLabSender(accounts[0].accountNumber);
    }
  }, [accounts, labSender]);

  const quickReceivers = useMemo(() => {
    const items: Array<{ accountNumber: string; label: string }> = [];
    const seen = new Set<string>();
    for (const acc of accounts) {
      if (acc.accountNumber !== labSender && !seen.has(acc.accountNumber)) {
        seen.add(acc.accountNumber);
        items.push({ accountNumber: acc.accountNumber, label: `My ${acc.accountType}` });
      }
    }
    for (const rec of sandboxRecipients) {
      if (rec.accountNumber !== labSender && !seen.has(rec.accountNumber)) {
        seen.add(rec.accountNumber);
        items.push({ accountNumber: rec.accountNumber, label: rec.label });
      }
    }
    return items;
  }, [accounts, sandboxRecipients, labSender]);

  useEffect(() => {
    if (!labReceiver && quickReceivers.length > 0) {
      setLabReceiver(quickReceivers[0].accountNumber);
    }
  }, [quickReceivers, labReceiver]);

  const loadTabData = useCallback(async (tab: LedgerTab, force: boolean, signal?: AbortSignal) => {
    if (!isLiveApi) return;
    if (!force) {
      if (tab === 'ledger' && entriesLoaded) return;
      if (tab === 'reconciliation' && reconciliation && outbox) return;
      if (tab === 'proof-lab' && recipientsLoaded && trialBalance) return;
    }

    setLoading(true);
    setErrorMsg(null);
    try {
      if (tab === 'ledger') {
        const [tb, ledgerRows] = await Promise.all([
          bankingApiClient.getTrialBalance(signal),
          bankingApiClient.getLedgerEntries(signal),
        ]);
        if (signal?.aborted) return;
        setTrialBalance(tb);
        setEntries(ledgerRows);
        setEntriesLoaded(true);
      } else if (tab === 'reconciliation') {
        const [recon, outboxData] = await Promise.all([
          bankingApiClient.getReconciliation(signal),
          bankingApiClient.getOutboxStatus(signal),
        ]);
        if (signal?.aborted) return;
        setReconciliation(recon);
        setTrialBalance(recon.trialBalance);
        setOutbox(outboxData);
      } else {
        const [tb, recipients] = await Promise.all([
          !force && trialBalance ? Promise.resolve(trialBalance) : bankingApiClient.getTrialBalance(signal),
          recipientsLoaded ? Promise.resolve(sandboxRecipients) : bankingApiClient.getSandboxRecipients(signal).catch(() => [] as SandboxRecipient[]),
        ]);
        if (signal?.aborted) return;
        setTrialBalance(tb);
        setSandboxRecipients(recipients);
        setRecipientsLoaded(true);
      }
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') return;
      setErrorMsg(err instanceof Error ? err.message : 'Unable to reach Ledger service.');
    } finally {
      if (!signal?.aborted) setLoading(false);
    }
  }, [isLiveApi, entriesLoaded, reconciliation, outbox, recipientsLoaded, trialBalance, sandboxRecipients]);

  useEffect(() => {
    if (!isLiveApi) return;
    const controller = new AbortController();
    void loadTabData(activeTab, false, controller.signal);
    return () => controller.abort();
  }, [isLiveApi, activeTab, loadTabData]);

  const formatTimestamp = useCallback(
    (iso: string) => formatDate(iso, preferences.dateFormat, true),
    [preferences.dateFormat]
  );

  const filteredEntries = useMemo(() => {
    const q = entrySearch.trim().toLowerCase();
    return entries.filter((row) => {
      if (entryFilter !== 'ALL' && row.entryType !== entryFilter) return false;
      if (!q) return true;
      return (
        row.accountCode.toLowerCase().includes(q) ||
        row.referenceId.toLowerCase().includes(q) ||
        row.eventType.toLowerCase().includes(q) ||
        row.description.toLowerCase().includes(q)
      );
    });
  }, [entries, entryFilter, entrySearch]);

  const visibleEntries = useMemo(
    () => (showAllEntries ? filteredEntries : filteredEntries.slice(0, INITIAL_VISIBLE_ENTRIES)),
    [filteredEntries, showAllEntries]
  );

  async function handleRepairReconciliation() {
    setRepairBusy(true);
    setErrorMsg(null);
    setActionMsg(null);
    try {
      const report = await bankingApiClient.repairReconciliation();
      setReconciliation(report);
      setTrialBalance(report.trialBalance);
      setEntriesLoaded(false);
      setActionMsg(
        `3-Way Reconciliation complete: ${report.matchedCount} matched, ${report.repairedCount} repaired, ${report.missingCount} missing.`
      );
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Reconciliation repair failed.');
    } finally {
      setRepairBusy(false);
    }
  }

  async function runLab(mode: 'double-spend' | 'idempotency' | 'outbox') {
    setLabBusy(mode);
    setErrorMsg(null);
    setActionMsg(null);
    try {
      if (mode === 'double-spend') {
        const res = await bankingApiClient.runDoubleSpendLab({
          senderAccountNumber: labSender,
          receiverAccountNumber: labReceiver,
          concurrency: labConcurrency,
        });
        setDoubleSpendResult(res);
        setTrialBalance(res.trialBalance);
        setActionMsg(
          `Double-Spend Attack (${res.concurrency} parallel threads): ${res.acceptedCount} accepted, ${res.rejectedCount} rejected, drift ${formatCurrency(res.drift, currency, false)}.`
        );
      } else if (mode === 'idempotency') {
        const res = await bankingApiClient.runIdempotencyStorm({
          senderAccountNumber: labSender,
          receiverAccountNumber: labReceiver,
          amount: Number(stormAmount) || 10,
          concurrency: labConcurrency,
        });
        setStormResult(res);
        setTrialBalance(res.trialBalance);
        setActionMsg(
          `Idempotency Storm (${res.concurrency} duplicate requests): ${res.uniqueTransactionCount} unique tx created, drift ${formatCurrency(res.drift, currency, false)}.`
        );
      } else {
        const res = await bankingApiClient.runOutboxRecovery();
        setOutboxResult(res);
        setTrialBalance(res.trialBalance);
        setActionMsg(
          res.recovered
            ? 'Outbox Fault Recovery PASS: failed broker event automatically retried and settled as SENT.'
            : 'Outbox probe created; click Refresh in a moment to observe relay completion.'
        );
      }
      setEntriesLoaded(false);
      setReconciliation(null);
      setOutbox(null);
      onLedgerMutated();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Proof Lab execution failed.');
    } finally {
      setLabBusy(null);
    }
  }

  if (!isLiveApi) {
    return (
      <div className="card card-padded">
        <EmptyState
          title="Live Microservice Mode Required"
          description="Double-Entry General Ledger, 3-Way Reconciliation, Transactional Outbox Relay, and the Concurrency & Chaos Proof Lab run against live Spring Boot, MySQL, and Kafka microservices."
          actionLabel="Switch to Live API Mode"
          onAction={onConnectLiveApi}
        />
      </div>
    );
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
      {/* Sub-navigation & Live Invariant Header */}
      <div className="card card-padded">
        <div className="card-header" style={{ flexWrap: 'wrap', marginBottom: '16px' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '10px', flexWrap: 'wrap' }}>
            <Scale size={20} color="var(--color-deep-green)" />
            <div>
              <h2 className="card-title">Ledger Core, Reconciliation & Proof Lab</h2>
              <p className="card-subtitle">
                Event-sourced double-entry journal postings (`SUM(DEBIT) == SUM(CREDIT)`), transactional outbox relay, and live concurrency verification
              </p>
            </div>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: '10px', flexWrap: 'wrap' }}>
            {trialBalance ? (
              <span className={`status-badge status-badge--${trialBalance.balanced ? 'success' : 'danger'}`}>
                {trialBalance.balanced ? <CheckCircle2 size={13} /> : <AlertTriangle size={13} />}
                {trialBalance.balanced ? 'Trial Balance Verified • Zero Drift' : `Drift Detected: ${formatCurrency(trialBalance.drift, currency, false)}`}
              </span>
            ) : null}
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              onClick={() => void loadTabData(activeTab, true)}
              disabled={loading}
            >
              <RefreshCw size={14} />
              {loading ? 'Refreshing…' : 'Refresh Tab'}
            </button>
          </div>
        </div>

        <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'ledger' ? 'btn-primary' : 'btn-secondary'}`}
            onClick={() => setActiveTab('ledger')}
          >
            <ShieldCheck size={14} />
            Double-Entry Ledger & Trial Balance
          </button>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'reconciliation' ? 'btn-primary' : 'btn-secondary'}`}
            onClick={() => setActiveTab('reconciliation')}
          >
            <GitCompare size={14} />
            3-Way Reconciliation & Outbox
          </button>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'proof-lab' ? 'btn-primary' : 'btn-secondary'}`}
            onClick={() => setActiveTab('proof-lab')}
          >
            <FlaskConical size={14} />
            Concurrency & Chaos Proof Lab
          </button>
        </div>
      </div>

      {errorMsg ? (
        <div className="banner banner--danger" role="alert">
          <span>{errorMsg}</span>
        </div>
      ) : null}

      {actionMsg ? (
        <div className="banner banner--success" role="status">
          <span>{actionMsg}</span>
        </div>
      ) : null}

      {/* Trial Balance KPI Strip */}
      <div className="stats-strip">
        <div className="stat-tile">
          <div className="stat-tile-label">Total Ledger Debits</div>
          <div className="stat-tile-value">
            {trialBalance ? formatCurrency(trialBalance.totalDebits, currency, balancesHidden) : '—'}
          </div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Total Ledger Credits</div>
          <div className="stat-tile-value">
            {trialBalance ? formatCurrency(trialBalance.totalCredits, currency, balancesHidden) : '—'}
          </div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">Trial Balance Drift</div>
          <div className="stat-tile-value" style={{ color: trialBalance?.balanced === false ? 'var(--status-danger-text)' : 'var(--color-deep-green)' }}>
            {trialBalance ? formatCurrency(trialBalance.drift, currency, false) : '—'}
          </div>
        </div>
        <div className="stat-tile">
          <div className="stat-tile-label">In-Transit Clearing / Journals</div>
          <div className="stat-tile-value">
            {trialBalance
              ? `${formatCurrency(trialBalance.inTransitClearingBalance, currency, balancesHidden)} · ${trialBalance.totalJournals}`
              : '—'}
          </div>
        </div>
      </div>

      {/* TAB 1: Double-Entry Ledger */}
      {activeTab === 'ledger' ? (
        <div className="card">
          <div className="filter-toolbar">
            <div className="filter-search-wrap" style={{ flex: 1, minWidth: '200px' }}>
              <input
                type="search"
                className="input input-sm"
                placeholder="Search account code, reference ID, or event type…"
                value={entrySearch}
                onChange={(e) => setEntrySearch(e.target.value)}
              />
            </div>
            <div className="filter-select-group" style={{ display: 'flex', gap: '8px' }}>
              <select
                className="select select-sm"
                aria-label="Filter entry side"
                value={entryFilter}
                onChange={(e) => setEntryFilter(e.target.value as 'ALL' | 'DEBIT' | 'CREDIT')}
              >
                <option value="ALL">All Legs (DEBIT & CREDIT)</option>
                <option value="DEBIT">DEBIT Legs Only</option>
                <option value="CREDIT">CREDIT Legs Only</option>
              </select>
            </div>
          </div>

          <div
            className="banner banner--info"
            style={{ margin: '0 var(--space-5) var(--space-3)', fontSize: '0.8125rem' }}
          >
            <span>
              <strong>Double-Entry Bookkeeping:</strong> Every event writes paired <strong>DEBIT (&minus;)</strong> and{' '}
              <strong>CREDIT (+)</strong> legs (<code>Drift = ₹0.00</code>). Saga transfers route via{' '}
              <code>CLEARING:IN_TRANSIT</code> in 2 phases (<code>TRANSFER_HOLD</code> &rarr; <code>TRANSFER_SETTLED</code> /{' '}
              <code>TRANSFER_REVERSAL</code>), emitting 4 rows per completed transfer.
            </span>
          </div>

          {filteredEntries.length === 0 ? (
            <EmptyState
              title="No ledger postings yet"
              description="Make a transfer, complete a Razorpay deposit, run Reconciliation Backfill, or execute a Proof Lab experiment to generate balanced double-entry journal rows."
            />
          ) : (
            <>
              <div className="table-wrap">
                <table className={`data-table${preferences.tableDensity === 'compact' ? ' is-compact' : ''}`}>
                  <thead>
                    <tr>
                      <th>Time</th>
                      <th>Event</th>
                      <th>Account Code</th>
                      <th>Type</th>
                      <th>Leg</th>
                      <th>Reference</th>
                      <th className="table-align-right">Amount</th>
                    </tr>
                  </thead>
                  <tbody>
                    {visibleEntries.map((entry) => (
                      <tr key={entry.id} style={{ cursor: 'default' }}>
                        <td>{entry.createdAt ? formatTimestamp(entry.createdAt) : '—'}</td>
                        <td>
                          <div style={{ fontWeight: 600 }}>{entry.eventType}</div>
                          {entry.description ? (
                            <div style={{ fontSize: '0.75rem', color: 'var(--color-text-secondary)' }}>{entry.description}</div>
                          ) : null}
                        </td>
                        <td style={{ fontFamily: 'monospace', fontSize: '0.8125rem' }}>{entry.accountCode}</td>
                        <td>{entry.accountType}</td>
                        <td>
                          <span className={`status-badge status-badge--${statusTone(entry.entryType)}`}>
                            {entry.entryType}
                          </span>
                        </td>
                        <td style={{ fontFamily: 'monospace', fontSize: '0.75rem' }}>
                          {entry.referenceId ? entry.referenceId.slice(0, 14) : entry.journalId.slice(0, 12)}
                        </td>
                        <td className="table-align-right">
                          <span className={entry.entryType === 'CREDIT' ? 'amount-credit' : 'amount-debit'}>
                            {entry.entryType === 'CREDIT' ? '+' : '-'}
                            {formatCurrency(entry.amount, currency, balancesHidden)}
                          </span>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              <div className="mobile-card-list">
                {visibleEntries.map((entry) => (
                  <div key={entry.id} className="mobile-card-item">
                    <div className="mobile-card-top">
                      <div>
                        <div style={{ fontWeight: 600 }}>{entry.eventType}</div>
                        <div style={{ fontFamily: 'monospace', fontSize: '0.75rem', color: 'var(--color-text-secondary)' }}>
                          {entry.accountCode}
                        </div>
                      </div>
                      <span className={`status-badge status-badge--${statusTone(entry.entryType)}`}>
                        {entry.entryType}
                      </span>
                    </div>
                    <div className="mobile-card-bottom">
                      <span>{entry.createdAt ? formatTimestamp(entry.createdAt) : '—'}</span>
                      <strong>{formatCurrency(entry.amount, currency, balancesHidden)}</strong>
                    </div>
                  </div>
                ))}
              </div>

              {filteredEntries.length > INITIAL_VISIBLE_ENTRIES ? (
                <div className="pagination-bar">
                  <span className="pagination-info">
                    Showing {visibleEntries.length} of {filteredEntries.length} ledger postings
                  </span>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => setShowAllEntries((prev) => !prev)}
                  >
                    {showAllEntries ? 'Show top 40' : `Show all ${filteredEntries.length}`}
                  </button>
                </div>
              ) : null}
            </>
          )}
        </div>
      ) : null}

      {/* TAB 2: 3-Way Reconciliation & Outbox */}
      {activeTab === 'reconciliation' ? (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
          <div className="card card-padded">
            <div className="card-header" style={{ flexWrap: 'wrap' }}>
              <div>
                <h3 className="card-title">Cross-Database 3-Way Reconciliation</h3>
                <p className="card-subtitle">
                  Verifies `payment_db` & `transaction_db` operational rows against immutable `ledger_db` journals
                </p>
              </div>
              <button
                type="button"
                className="btn btn-primary btn-sm"
                onClick={() => void handleRepairReconciliation()}
                disabled={repairBusy}
              >
                <Wrench size={14} />
                {repairBusy ? 'Reconciling & Repairing…' : 'Backfill & Repair Missing Entries'}
              </button>
            </div>

            {reconciliation ? (
              <>
                <div style={{ display: 'flex', gap: '16px', flexWrap: 'wrap', marginBottom: '16px', fontSize: '0.875rem' }}>
                  <span><strong>Checked:</strong> {reconciliation.totalChecked}</span>
                  <span><strong>Matched:</strong> {reconciliation.matchedCount}</span>
                  <span><strong>Missing:</strong> {reconciliation.missingCount}</span>
                  <span><strong>Repaired:</strong> {reconciliation.repairedCount}</span>
                </div>

                {reconciliation.items.length === 0 ? (
                  <EmptyState
                    title="No operational records in scope"
                    description="Create a transfer or Razorpay order to observe 3-way reconciliation."
                  />
                ) : (
                  <div className="table-wrap">
                    <table className="data-table is-compact">
                      <thead>
                        <tr>
                          <th>Source DB</th>
                          <th>Reference ID</th>
                          <th>Account(s)</th>
                          <th>Source Status</th>
                          <th>Recon Verdict</th>
                          <th className="table-align-right">Amount</th>
                        </tr>
                      </thead>
                      <tbody>
                        {reconciliation.items.map((item) => (
                          <tr key={`${item.source}-${item.referenceId}`} style={{ cursor: 'default' }}>
                            <td>{item.source}</td>
                            <td style={{ fontFamily: 'monospace', fontSize: '0.75rem' }}>{item.referenceId}</td>
                            <td style={{ fontFamily: 'monospace', fontSize: '0.75rem' }}>{item.accountNumber}</td>
                            <td>{item.sourceStatus}</td>
                            <td>
                              <span className={`status-badge status-badge--${statusTone(item.reconciliationStatus)}`}>
                                {item.reconciliationStatus}
                              </span>
                            </td>
                            <td className="table-align-right">{formatCurrency(item.amount, currency, balancesHidden)}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </>
            ) : (
              <p className="card-subtitle">Loading reconciliation report…</p>
            )}
          </div>

          <div className="dashboard-split" style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))' }}>
            <OutboxCard title="Transaction Service Outbox" summary={outbox?.transactionOutbox} formatTimestamp={formatTimestamp} />
            <OutboxCard title="Payment Service Outbox" summary={outbox?.paymentOutbox} formatTimestamp={formatTimestamp} />
          </div>
        </div>
      ) : null}

      {/* TAB 3: Concurrency & Chaos Proof Lab */}
      {activeTab === 'proof-lab' ? (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
          <div className="card card-padded">
            <div className="card-header">
              <div>
                <h3 className="card-title">Proof Lab Parameters</h3>
                <p className="card-subtitle">
                  Fires real concurrent requests through Spring Boot, MySQL Pessimistic Locks (`FOR UPDATE`), Redis + SHA-256 Idempotency, and Transactional Outbox
                </p>
              </div>
            </div>

            <div className="form-grid" style={{ marginBottom: '14px' }}>
              <div className="field-group">
                <label className="field-label" htmlFor="lab-sender">Sender Account</label>
                <select
                  id="lab-sender"
                  className="select select-sm"
                  value={labSender}
                  onChange={(e) => setLabSender(e.target.value)}
                >
                  {accounts.map((acc) => (
                    <option key={acc.accountNumber} value={acc.accountNumber}>
                      {acc.accountNumber} · {acc.accountType} ({formatCurrency(acc.balance, currency, balancesHidden)})
                    </option>
                  ))}
                </select>
              </div>

              <div className="field-group">
                <label className="field-label" htmlFor="lab-receiver">Receiver Account</label>
                <input
                  id="lab-receiver"
                  className="input input-sm"
                  value={labReceiver}
                  onChange={(e) => setLabReceiver(e.target.value)}
                  placeholder="Enter counterparty account number"
                />
                {quickReceivers.length > 0 ? (
                  <div style={{ display: 'flex', gap: '6px', flexWrap: 'wrap', marginTop: '4px' }}>
                    {quickReceivers.map((rec) => (
                      <button
                        key={rec.accountNumber}
                        type="button"
                        className="btn btn-secondary btn-sm"
                        style={{ height: '24px', fontSize: '11px', padding: '0 8px' }}
                        onClick={() => setLabReceiver(rec.accountNumber)}
                      >
                        {rec.label} ({rec.accountNumber})
                      </button>
                    ))}
                  </div>
                ) : null}
              </div>

              <div className="field-group">
                <label className="field-label" htmlFor="lab-concurrency">Concurrent Threads (2–10)</label>
                <select
                  id="lab-concurrency"
                  className="select select-sm"
                  value={labConcurrency}
                  onChange={(e) => setLabConcurrency(Number(e.target.value))}
                >
                  {[4, 6, 8, 10].map((n) => (
                    <option key={n} value={n}>{n} parallel threads</option>
                  ))}
                </select>
              </div>

              <div className="field-group">
                <label className="field-label" htmlFor="lab-storm-amount">Idempotency Storm Amount (INR)</label>
                <input
                  id="lab-storm-amount"
                  type="number"
                  min={1}
                  step="1"
                  className="input input-sm"
                  value={stormAmount}
                  onChange={(e) => setStormAmount(e.target.value)}
                />
              </div>
            </div>

            <div className="insights-grid" style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
              <div className="card card-padded">
                <h4 style={{ fontWeight: 600, marginBottom: '6px' }}>1. Double-Spend Race Attack</h4>
                <p className="card-subtitle" style={{ marginBottom: '12px' }}>
                  Sends {labConcurrency} simultaneous 70%-balance transfers behind a barrier to test `SELECT ... FOR UPDATE`.
                </p>
                <button
                  type="button"
                  className="btn btn-primary btn-sm"
                  disabled={labBusy !== null || !labSender || !labReceiver}
                  onClick={() => void runLab('double-spend')}
                >
                  <Play size={14} />
                  {labBusy === 'double-spend' ? 'Attacking…' : 'Launch Race Attack'}
                </button>
              </div>

              <div className="card card-padded">
                <h4 style={{ fontWeight: 600, marginBottom: '6px' }}>2. Idempotency Key Storm</h4>
                <p className="card-subtitle" style={{ marginBottom: '12px' }}>
                  Fires {labConcurrency} identical retries sharing one `Idempotency-Key` concurrently to verify single execution.
                </p>
                <button
                  type="button"
                  className="btn btn-primary btn-sm"
                  disabled={labBusy !== null || !labSender || !labReceiver}
                  onClick={() => void runLab('idempotency')}
                >
                  <Activity size={14} />
                  {labBusy === 'idempotency' ? 'Running Storm…' : 'Run Idempotency Storm'}
                </button>
              </div>

              <div className="card card-padded">
                <h4 style={{ fontWeight: 600, marginBottom: '6px' }}>3. Outbox Fault Recovery</h4>
                <p className="card-subtitle" style={{ marginBottom: '12px' }}>
                  Injects a failed Kafka publish probe (`attempts=1`) and verifies the relay auto-recovers it to `SENT`.
                </p>
                <button
                  type="button"
                  className="btn btn-primary btn-sm"
                  disabled={labBusy !== null}
                  onClick={() => void runLab('outbox')}
                >
                  <RefreshCw size={14} />
                  {labBusy === 'outbox' ? 'Testing Relay…' : 'Test Outbox Recovery'}
                </button>
              </div>
            </div>
          </div>

          {doubleSpendResult ? (
            <ProofLabAttemptsCard
              title="Double-Spend Race Verdict"
              subtitle={`${doubleSpendResult.concurrency} threads × ${formatCurrency(doubleSpendResult.attackAmountPerRequest, currency, false)} attempted simultaneously`}
              passed={doubleSpendResult.passed}
              passLabel="PASS • Mutual Exclusion Preserved"
              metrics={[
                { label: 'Before', value: formatCurrency(doubleSpendResult.balanceBefore, currency, false) },
                { label: 'After', value: formatCurrency(doubleSpendResult.balanceAfter, currency, false) },
                { label: 'Accepted', value: doubleSpendResult.acceptedCount },
                { label: 'Rejected', value: doubleSpendResult.rejectedCount },
                { label: 'Balance Drift', value: formatCurrency(doubleSpendResult.drift, currency, false) },
              ]}
              attempts={doubleSpendResult.attempts}
              showKeyColumn={false}
            />
          ) : null}

          {stormResult ? (
            <ProofLabAttemptsCard
              title="Idempotency Storm Verdict"
              subtitle={`${stormResult.concurrency} concurrent requests sharing one Idempotency-Key (${formatCurrency(stormResult.stormAmount, currency, false)})`}
              passed={stormResult.passed}
              passLabel="PASS • Exactly-Once Execution"
              metrics={[
                { label: 'Before', value: formatCurrency(stormResult.balanceBefore, currency, false) },
                { label: 'After', value: formatCurrency(stormResult.balanceAfter, currency, false) },
                { label: 'Unique Transactions', value: stormResult.uniqueTransactionCount },
                { label: 'Actual Debited', value: formatCurrency(stormResult.actualDebited, currency, false) },
                { label: 'Drift', value: formatCurrency(stormResult.drift, currency, false) },
              ]}
              attempts={stormResult.attempts}
              showKeyColumn
            />
          ) : null}

          {outboxResult ? (
            <div className="card card-padded">
              <div className="card-header">
                <div>
                  <h3 className="card-title">Outbox Durable Recovery Verdict</h3>
                  <p className="card-subtitle">Probe ID: {outboxResult.initialEvent?.id}</p>
                </div>
                <span className={`status-badge status-badge--${outboxResult.recovered ? 'success' : 'warning'}`}>
                  {outboxResult.recovered ? 'PASS • Auto-Recovered to SENT' : 'PENDING'}
                </span>
              </div>
              <div className="detail-list">
                <div className="detail-row">
                  <span className="detail-key">Initial Injected State</span>
                  <span className="detail-value">
                    {outboxResult.initialEvent.status} · attempts={outboxResult.initialEvent.attempts} · {outboxResult.initialEvent.lastError}
                  </span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">Final Relay State</span>
                  <span className="detail-value">
                    {outboxResult.finalEvent.status} · attempts={outboxResult.finalEvent.attempts} · {outboxResult.finalEvent.sentAt || 'pending'}
                  </span>
                </div>
              </div>
            </div>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
