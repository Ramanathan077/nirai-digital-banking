import { CheckCircle2, RotateCcw, Server } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { bankingApiClient, getApiBaseUrl } from '../services/apiClient';
import type { BankAccount, DateDisplayFormat, TableDensity, UserPreferences } from '../types/banking';
import { formatAccountType, maskAccountNumber } from '../utils/formatters';

interface SettingsPageProps {
  accounts: BankAccount[];
  preferences: UserPreferences;
  dataSource: 'demo' | 'api';
  trackedAccounts: string[];
  onSavePreferences: (next: UserPreferences) => void;
  onResetPreferences: () => void;
  onConnectLiveApi: (accountNumbers: string[]) => void;
  onSwitchToDemo: () => void;
  onSimulateError: () => void;
}

interface FormErrors {
  displayName?: string;
  contactEmail?: string;
  contactPhone?: string;
}

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PHONE_PATTERN = /^[+\d()\s-]{7,24}$/;
const ACCOUNT_NUM_PATTERN = /^\d{12}$/;

export default function SettingsPage({
  accounts,
  preferences,
  dataSource,
  trackedAccounts,
  onSavePreferences,
  onResetPreferences,
  onConnectLiveApi,
  onSwitchToDemo,
  onSimulateError,
}: SettingsPageProps) {
  const [draft, setDraft] = useState<UserPreferences>(preferences);
  const [errors, setErrors] = useState<FormErrors>({});
  const [savedNotice, setSavedNotice] = useState<string | null>(null);
  const [confirmReset, setConfirmReset] = useState(false);

  const [accountInput, setAccountInput] = useState(() => trackedAccounts.join(', '));
  const [apiInputError, setApiInputError] = useState<string | null>(null);
  const [gatewayStatus, setGatewayStatus] = useState<string | null>(null);
  const [checkingGateway, setCheckingGateway] = useState(false);

  useEffect(() => {
    setDraft(preferences);
  }, [preferences]);

  useEffect(() => {
    setAccountInput(trackedAccounts.join(', '));
  }, [trackedAccounts]);

  const validate = (next: UserPreferences): FormErrors => {
    const nextErrors: FormErrors = {};
    if (next.displayName.trim().length < 2) {
      nextErrors.displayName = 'Display name must be at least 2 characters.';
    }
    if (!EMAIL_PATTERN.test(next.contactEmail.trim())) {
      nextErrors.contactEmail = 'Enter a valid email address.';
    }
    if (!PHONE_PATTERN.test(next.contactPhone.trim())) {
      nextErrors.contactPhone = 'Enter a valid contact phone number.';
    }
    return nextErrors;
  };

  const handleSubmit = (event: FormEvent) => {
    event.preventDefault();
    const validationErrors = validate(draft);
    setErrors(validationErrors);
    if (Object.keys(validationErrors).length > 0) {
      setSavedNotice(null);
      return;
    }

    onSavePreferences({
      ...draft,
      displayName: draft.displayName.trim(),
      contactEmail: draft.contactEmail.trim(),
      contactPhone: draft.contactPhone.trim(),
    });
    setConfirmReset(false);
    setSavedNotice('Preferences saved locally for this browser session.');
  };

  const handleConfirmReset = () => {
    onResetPreferences();
    setErrors({});
    setConfirmReset(false);
    setSavedNotice('Display preferences restored to defaults.');
  };

  const handleApiConnectSubmit = (event: FormEvent) => {
    event.preventDefault();
    const parsed = accountInput
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);

    const invalid = parsed.find((n) => !ACCOUNT_NUM_PATTERN.test(n));
    if (invalid) {
      setApiInputError(`"${invalid}" is not a valid 12-digit account number.`);
      return;
    }

    setApiInputError(null);
    onConnectLiveApi(parsed);
  };

  const handleCheckGateway = async () => {
    setCheckingGateway(true);
    setGatewayStatus(null);
    try {
      const res = await bankingApiClient.checkGatewayHealth();
      setGatewayStatus(`API Gateway reachable (status: ${res.status}).`);
    } catch (err) {
      setGatewayStatus(
        err instanceof Error ? err.message : 'Unable to reach API Gateway (:8080).'
      );
    } finally {
      setCheckingGateway(false);
    }
  };

  return (
    <div className="settings-grid">
      <form className="card card-padded" onSubmit={handleSubmit} noValidate>
        <div className="card-header">
          <div>
            <h2 className="card-title">Profile &amp; Display Preferences</h2>
            <p className="card-subtitle">
              Local UI preferences stored in browser storage. Core database records are read-only.
            </p>
          </div>
        </div>

        {savedNotice ? (
          <div className="banner banner--success" role="status" style={{ marginBottom: 'var(--space-4)' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
              <CheckCircle2 size={16} />
              <span>{savedNotice}</span>
            </div>
          </div>
        ) : null}

        <div className="form-grid">
          <div className="field-group">
            <label className="field-label" htmlFor="pref-display-name">
              Account holder label
            </label>
            <input
              id="pref-display-name"
              type="text"
              className={`input${errors.displayName ? ' is-invalid' : ''}`}
              value={draft.displayName}
              onChange={(e) => {
                setDraft((prev) => ({ ...prev, displayName: e.target.value }));
                setSavedNotice(null);
              }}
              aria-invalid={Boolean(errors.displayName)}
            />
            {errors.displayName ? <span className="field-error">{errors.displayName}</span> : null}
          </div>

          <div className="field-group">
            <label className="field-label" htmlFor="pref-email">
              Display email
            </label>
            <input
              id="pref-email"
              type="email"
              className={`input${errors.contactEmail ? ' is-invalid' : ''}`}
              value={draft.contactEmail}
              onChange={(e) => {
                setDraft((prev) => ({ ...prev, contactEmail: e.target.value }));
                setSavedNotice(null);
              }}
              aria-invalid={Boolean(errors.contactEmail)}
            />
            {errors.contactEmail ? (
              <span className="field-error">{errors.contactEmail}</span>
            ) : null}
          </div>

          <div className="field-group">
            <label className="field-label" htmlFor="pref-phone">
              Contact phone
            </label>
            <input
              id="pref-phone"
              type="tel"
              className={`input${errors.contactPhone ? ' is-invalid' : ''}`}
              value={draft.contactPhone}
              onChange={(e) => {
                setDraft((prev) => ({ ...prev, contactPhone: e.target.value }));
                setSavedNotice(null);
              }}
              aria-invalid={Boolean(errors.contactPhone)}
            />
            {errors.contactPhone ? (
              <span className="field-error">{errors.contactPhone}</span>
            ) : null}
          </div>

          <div className="field-group">
            <label className="field-label" htmlFor="pref-default-account">
              Primary overview account
            </label>
            <select
              id="pref-default-account"
              className="select"
              value={draft.defaultAccountNumber}
              onChange={(e) => {
                setDraft((prev) => ({ ...prev, defaultAccountNumber: e.target.value }));
                setSavedNotice(null);
              }}
            >
              {accounts.map((acc) => (
                <option key={acc.id} value={acc.accountNumber}>
                  {formatAccountType(acc.accountType)} ({maskAccountNumber(acc.accountNumber)})
                </option>
              ))}
            </select>
          </div>

          <div className="field-group">
            <label className="field-label" htmlFor="pref-date-format">
              Date format
            </label>
            <select
              id="pref-date-format"
              className="select"
              value={draft.dateFormat}
              onChange={(e) => {
                setDraft((prev) => ({
                  ...prev,
                  dateFormat: e.target.value as DateDisplayFormat,
                }));
                setSavedNotice(null);
              }}
            >
              <option value="medium">Dec 13, 2026</option>
              <option value="iso">2026-12-13 (ISO)</option>
            </select>
          </div>

          <div className="field-group">
            <label className="field-label" htmlFor="pref-density">
              Ledger table density
            </label>
            <select
              id="pref-density"
              className="select"
              value={draft.tableDensity}
              onChange={(e) => {
                setDraft((prev) => ({
                  ...prev,
                  tableDensity: e.target.value as TableDensity,
                }));
                setSavedNotice(null);
              }}
            >
              <option value="comfortable">Comfortable</option>
              <option value="compact">Compact</option>
            </select>
          </div>

          <div className="field-group">
            <label className="field-label" htmlFor="pref-page-size">
              Default rows per page
            </label>
            <select
              id="pref-page-size"
              className="select"
              value={draft.defaultPageSize}
              onChange={(e) => {
                setDraft((prev) => ({
                  ...prev,
                  defaultPageSize: Number(e.target.value) as 10 | 20 | 50,
                }));
                setSavedNotice(null);
              }}
            >
              <option value={10}>10 rows</option>
              <option value={20}>20 rows</option>
              <option value={50}>50 rows</option>
            </select>
          </div>
        </div>

        <div style={{ marginTop: 'var(--space-4)' }}>
          <div className="toggle-row">
            <div>
              <div className="ledger-primary">Mask balances on startup</div>
              <div className="field-hint">
                Hides monetary figures across Overview, Accounts, and Ledgers until toggled visible.
              </div>
            </div>
            <button
              type="button"
              role="switch"
              aria-checked={draft.hideBalancesOnLoad}
              aria-label="Mask balances on startup"
              className={`switch-btn${draft.hideBalancesOnLoad ? ' is-on' : ''}`}
              onClick={() => {
                setDraft((prev) => ({
                  ...prev,
                  hideBalancesOnLoad: !prev.hideBalancesOnLoad,
                }));
                setSavedNotice(null);
              }}
            >
              <span className="switch-thumb" />
            </button>
          </div>
        </div>

        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            flexWrap: 'wrap',
            gap: 'var(--space-3)',
            marginTop: 'var(--space-5)',
            paddingTop: 'var(--space-4)',
            borderTop: '1px solid var(--color-border)',
          }}
        >
          {confirmReset ? (
            <div style={{ display: 'flex', alignItems: 'center', gap: 'var(--space-2)' }}>
              <span className="field-hint">Restore defaults?</span>
              <button
                type="button"
                className="btn btn-danger-outline btn-sm"
                onClick={handleConfirmReset}
              >
                Confirm reset
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => setConfirmReset(false)}
              >
                Cancel
              </button>
            </div>
          ) : (
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              onClick={() => setConfirmReset(true)}
            >
              <RotateCcw size={14} />
              <span>Reset defaults</span>
            </button>
          )}

          <button type="submit" className="btn btn-primary">
            Save preferences
          </button>
        </div>
      </form>

      <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-4)' }}>
        <section className="card card-padded" aria-label="Backend integration status">
          <div className="card-header">
            <div>
              <h2 className="card-title">Data Source &amp; Live Backend</h2>
              <p className="card-subtitle">Switch between demonstration data and local Spring Boot APIs</p>
            </div>
            <Server size={18} color="var(--color-deep-green)" />
          </div>

          <div className="banner banner--info" style={{ marginBottom: 'var(--space-4)' }}>
            <span>
              Active mode:{' '}
              <strong>{dataSource === 'demo' ? 'Demonstration Dataset' : 'Live API Gateway (:8080)'}</strong>
            </span>
          </div>

          <form onSubmit={handleApiConnectSubmit} noValidate style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-3)', marginBottom: 'var(--space-4)' }}>
            <div className="field-group">
              <label className="field-label" htmlFor="live-account-numbers">
                Additional tracked account number(s) (optional)
              </label>
              <input
                id="live-account-numbers"
                type="text"
                className={`input input-sm mono-text${apiInputError ? ' is-invalid' : ''}`}
                placeholder="Optional: e.g. 004819203847"
                value={accountInput}
                onChange={(e) => {
                  setAccountInput(e.target.value);
                  setApiInputError(null);
                }}
              />
              {apiInputError ? (
                <span className="field-error">{apiInputError}</span>
              ) : (
                <span className="field-hint">
                  Signed-in user accounts load automatically via GET /api/v1/accounts ({getApiBaseUrl()}). Leave blank to sign in and create or view your own accounts.
                </span>
              )}
            </div>

            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 'var(--space-2)' }}>
              <button type="submit" className="btn btn-primary btn-sm">
                Load Live API
              </button>
              {dataSource === 'api' ? (
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={onSwitchToDemo}
                >
                  Use Demo Data
                </button>
              ) : null}
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={handleCheckGateway}
                disabled={checkingGateway}
              >
                {checkingGateway ? 'Checking…' : 'Ping Gateway'}
              </button>
            </div>

            {gatewayStatus ? <p className="field-hint">{gatewayStatus}</p> : null}
          </form>

          <dl className="detail-list">
            <div className="detail-row">
              <dt className="detail-key">API Gateway</dt>
              <dd className="detail-value mono-text" style={{ fontSize: 'var(--text-xs)' }}>
                http://localhost:8080
              </dd>
            </div>
            <div className="detail-row">
              <dt className="detail-key">account_db</dt>
              <dd className="detail-value">Account Service (:8081)</dd>
            </div>
            <div className="detail-row">
              <dt className="detail-key">transaction_db</dt>
              <dd className="detail-value">Transaction Service (:8082)</dd>
            </div>
            <div className="detail-row">
              <dt className="detail-key">payment_db</dt>
              <dd className="detail-value">Payment Service (:8083)</dd>
            </div>
            <div className="detail-row">
              <dt className="detail-key">Redis Fraud &amp; OTP</dt>
              <dd className="detail-value">Fraud Detection (:8084)</dd>
            </div>
          </dl>
        </section>

        <section className="card card-padded" aria-label="UI state diagnostics">
          <h3 style={{ fontSize: 'var(--text-h3)', fontWeight: 600 }}>UI Resilience Check</h3>
          <p className="card-subtitle" style={{ marginTop: 4 }}>
            Preview the recoverable error fallback state without generating console or network failures.
          </p>
          <div style={{ marginTop: 'var(--space-4)' }}>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              onClick={onSimulateError}
            >
              Preview error state
            </button>
          </div>
        </section>
      </div>
    </div>
  );
}
