import { useState, type FormEvent } from 'react';
import { bankingApiClient } from '../services/apiClient';

export function AuthScreen({
  onAuthenticated,
  onSwitchToDemo,
}: {
  onAuthenticated: () => void;
  onSwitchToDemo?: () => void;
}) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [registerMode, setRegisterMode] = useState(false);
  const [busy, setBusy] = useState(false);
  const [demoBusy, setDemoBusy] = useState(false);
  const [message, setMessage] = useState('');

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setMessage('');
    try {
      if (registerMode) {
        await bankingApiClient.register(email, password);
        setRegisterMode(false);
        setMessage('Customer account created. Sign in to continue.');
      } else {
        await bankingApiClient.login(email, password);
        onAuthenticated();
      }
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Sign-in failed.');
    } finally {
      setBusy(false);
    }
  }

  async function launchLiveSandbox() {
    setDemoBusy(true);
    setMessage('');
    try {
      await bankingApiClient.demoLogin();
      onAuthenticated();
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Unable to start live sandbox.');
    } finally {
      setDemoBusy(false);
    }
  }

  const anyBusy = busy || demoBusy;

  return (
    <main style={{ minHeight: '100vh', display: 'grid', placeItems: 'center', background: 'var(--color-bg, #f4f6f8)', padding: 24 }}>
      <form onSubmit={submit} style={{ width: 'min(100%, 440px)', background: 'white', borderRadius: 16, padding: 32, boxShadow: '0 12px 40px #172b4d18' }}>
        <p style={{ color: '#55706a', fontWeight: 700, letterSpacing: '.08em', marginBottom: 6 }}>NIRAI DIGITAL BANKING</p>
        <h1 style={{ marginTop: 0, marginBottom: 8 }}>{registerMode ? 'Create customer access' : 'Sign in'}</h1>
        <p style={{ color: '#667085', marginTop: 0 }}>Access live Spring Boot microservices, Kafka Saga transfers, fraud step-up OTP, and Razorpay settlements.</p>

        <div style={{ marginTop: 18, padding: 14, borderRadius: 12, background: '#f0f7f4', border: '1px solid #cce3da' }}>
          <button
            disabled={anyBusy}
            type="button"
            onClick={() => void launchLiveSandbox()}
            style={{ width: '100%', padding: '12px 14px', border: 0, borderRadius: 8, color: 'white', background: '#155e52', fontWeight: 700, fontSize: 14, cursor: anyBusy ? 'wait' : 'pointer' }}
          >
            {demoBusy ? 'Preparing Live Sandbox…' : 'Try Live Sandbox (1-Click)'}
          </button>
          <p style={{ margin: '8px 0 0', fontSize: 12, color: '#344640', lineHeight: 1.4 }}>
            Instant sign-in with pre-funded live accounts &amp; seeded counterparty on MySQL, Redis &amp; Kafka — no registration needed.
          </p>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 10, margin: '18px 0 4px', color: '#8a9893', fontSize: 12 }}>
          <span style={{ flex: 1, height: 1, background: '#e3e8e6' }} />
          <span>or sign in with your own account</span>
          <span style={{ flex: 1, height: 1, background: '#e3e8e6' }} />
        </div>

        <label style={{ display: 'grid', gap: 6, marginTop: 14 }}>Email
          <input required type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} style={{ padding: 12, border: '1px solid #ccd4d1', borderRadius: 8 }} />
        </label>
        <label style={{ display: 'grid', gap: 6, marginTop: 14 }}>Password
          <input required minLength={10} type="password" autoComplete={registerMode ? 'new-password' : 'current-password'} value={password} onChange={(e) => setPassword(e.target.value)} style={{ padding: 12, border: '1px solid #ccd4d1', borderRadius: 8 }} />
        </label>
        {message && <p role="status" style={{ color: message.includes('created') ? '#16794b' : '#b42318', marginTop: 14 }}>{message}</p>}
        <button disabled={anyBusy} type="submit" style={{ width: '100%', marginTop: 18, padding: 12, border: '1px solid #155e52', borderRadius: 8, color: '#155e52', background: 'white', fontWeight: 700, cursor: anyBusy ? 'wait' : 'pointer' }}>
          {busy ? 'Please wait…' : registerMode ? 'Create customer access' : 'Sign in'}
        </button>
        <button disabled={anyBusy} type="button" onClick={() => { setRegisterMode(!registerMode); setMessage(''); }} style={{ width: '100%', marginTop: 10, padding: 8, border: 0, background: 'transparent', color: '#155e52', cursor: 'pointer' }}>
          {registerMode ? 'Back to sign in' : 'Create customer access'}
        </button>
        {onSwitchToDemo ? (
          <button disabled={anyBusy} type="button" onClick={onSwitchToDemo} style={{ width: '100%', marginTop: 4, padding: 8, border: '1px solid #d4ddd9', borderRadius: 8, background: '#f8faf9', color: '#344640', fontSize: 13, cursor: 'pointer' }}>
            Preview Static UI (Offline Mock Data)
          </button>
        ) : null}
      </form>
    </main>
  );
}
