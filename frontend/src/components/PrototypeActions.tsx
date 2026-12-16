import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import type { BankAccount } from '../types/banking';
import {
  bankingApiClient,
  getAccessToken,
  loadRazorpayCheckoutScript,
  type SandboxRecipient,
} from '../services/apiClient';

type Action = 'account' | 'transfer' | 'payment' | 'admin';

interface PendingDemoOrder {
  paymentId: string;
  razorpayOrderId: string;
  amount: number;
  accountNumber: string;
}

interface RazorpaySuccessResponse {
  razorpay_order_id: string;
  razorpay_payment_id: string;
  razorpay_signature: string;
}

interface RazorpayCheckoutOptions {
  key: string;
  amount: number;
  currency: string;
  name: string;
  description: string;
  order_id: string;
  prefill?: { email?: string };
  theme?: { color?: string };
  handler: (response: RazorpaySuccessResponse) => void;
  modal?: { ondismiss?: () => void };
}

function tokenClaims(): { email: string; admin: boolean } {
  try {
    const token = getAccessToken();
    if (!token) return { email: '', admin: false };
    const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
    return { email: typeof payload.sub === 'string' ? payload.sub : '', admin: payload.role === 'ADMIN' };
  } catch { return { email: '', admin: false }; }
}

export function PrototypeActions({
  accounts, onRefresh, onAccountsChanged,
}: {
  accounts: BankAccount[]; onRefresh: () => void; onAccountsChanged: (numbers: string[]) => void;
}) {
  const [action, setAction] = useState<Action>('account');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [error, setError] = useState(false);
  const [pendingDemoOrder, setPendingDemoOrder] = useState<PendingDemoOrder | null>(null);
  const [sandboxRecipients, setSandboxRecipients] = useState<SandboxRecipient[]>([]);
  const [selectedSender, setSelectedSender] = useState<string>(() => accounts[0]?.accountNumber ?? '');
  const [receiverAccount, setReceiverAccount] = useState('');
  const [claims] = useState(tokenClaims);
  const email = claims.email;
  const timersRef = useRef<number[]>([]);

  useEffect(() => {
    if (accounts.length > 0 && !accounts.some((a) => a.accountNumber === selectedSender)) {
      setSelectedSender(accounts[0].accountNumber);
    }
  }, [accounts, selectedSender]);

  useEffect(() => {
    const controller = new AbortController();
    bankingApiClient
      .getSandboxRecipients(controller.signal)
      .then((list) => {
        if (!controller.signal.aborted) {
          setSandboxRecipients(list);
        }
      })
      .catch(() => {
        // Optional sandbox directory
      });
    return () => controller.abort();
  }, []);

  useEffect(() => {
    return () => {
      for (const id of timersRef.current) {
        window.clearTimeout(id);
      }
      timersRef.current = [];
    };
  }, []);

  const quickRecipients = useMemo(() => {
    const items: Array<{ accountNumber: string; label: string }> = [];
    const seen = new Set<string>();
    for (const acc of accounts) {
      if (acc.accountNumber !== selectedSender && !seen.has(acc.accountNumber)) {
        seen.add(acc.accountNumber);
        items.push({
          accountNumber: acc.accountNumber,
          label: `My ${acc.accountType} (${acc.accountNumber})`,
        });
      }
    }
    for (const r of sandboxRecipients) {
      if (r.accountNumber !== selectedSender && !seen.has(r.accountNumber)) {
        seen.add(r.accountNumber);
        items.push({
          accountNumber: r.accountNumber,
          label: `${r.label} (${r.accountNumber})`,
        });
      }
    }
    return items;
  }, [accounts, sandboxRecipients, selectedSender]);

  const scheduleRefreshes = () => {
    for (const delay of [800, 2000, 4000]) {
      const id = window.setTimeout(onRefresh, delay);
      timersRef.current.push(id);
    }
  };

  async function settleDemoOrder(outcome: 'COMPLETED' | 'FAILED') {
    if (!pendingDemoOrder) return;
    setBusy(true);
    setError(false);
    try {
      const updated = await bankingApiClient.completeDemoPayment(pendingDemoOrder.paymentId, outcome);
      setPendingDemoOrder(null);
      setMessage(
        updated.status === 'COMPLETED'
          ? `Demo payment completed (${updated.razorpayPaymentId}). Account ${updated.accountNumber} credited.`
          : `Demo payment marked as FAILED (${updated.failureReason ?? 'simulated'}).`
      );
      onRefresh();
      scheduleRefreshes();
    } catch (err) {
      setError(true);
      setMessage(err instanceof Error ? err.message : 'Unable to settle demo order.');
    } finally {
      setBusy(false);
    }
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    setBusy(true); setMessage(''); setError(false); setPendingDemoOrder(null);
    try {
      if (action === 'account') {
        const created = await bankingApiClient.createAccount({
          accountHolderName: String(form.get('holder') || ''), email,
          phone: String(form.get('phone') || ''),
          accountType: String(form.get('type') || 'SAVINGS') as 'SAVINGS' | 'CURRENT' | 'FIXED_DEPOSIT',
          initialDeposit: Number(form.get('deposit')),
        });
        onAccountsChanged([...new Set([...accounts.map((a) => a.accountNumber), created.accountNumber])]);
        setMessage(`Account ${created.accountNumber} created with ${Number(created.balance).toLocaleString('en-IN', { style: 'currency', currency: 'INR' })}.`);
        formElement.reset();
        onRefresh();
      } else if (action === 'transfer') {
        const sender = selectedSender || String(form.get('sender') || '');
        const receiver = receiverAccount.trim() || String(form.get('receiver') || '').trim();
        const tx = await bankingApiClient.transfer({
          senderAccountNumber: sender,
          receiverAccountNumber: receiver,
          amount: Number(form.get('amount')), description: String(form.get('description') || ''),
        });
        setMessage(`Transfer accepted: ${tx.id} (${tx.status}). Syncing fraud check & settlement…`);
        setReceiverAccount('');
        formElement.reset();
        onRefresh();
        scheduleRefreshes();
      } else if (action === 'payment') {
        const accountNumber = String(form.get('account') || '');
        const numericAmount = Number(form.get('amount'));
        const description = String(form.get('description') || '');
        const order = await bankingApiClient.createPaymentOrder({
          accountNumber,
          amount: numericAmount,
          description,
        });
        formElement.reset();
        onRefresh();

        if (order.razorpayKeyId === 'DEMO') {
          setPendingDemoOrder({
            paymentId: order.paymentId,
            razorpayOrderId: order.razorpayOrderId,
            amount: Number(order.amount),
            accountNumber,
          });
          setMessage(`Demo payment order ${order.razorpayOrderId} created. Use the button below to simulate completion or failure.`);
        } else {
          const loaded = await loadRazorpayCheckoutScript();
          const RazorpayCtor = (window as unknown as {
            Razorpay?: new (opts: RazorpayCheckoutOptions) => { open: () => void };
          }).Razorpay;

          if (!loaded || !RazorpayCtor) {
            setMessage(`Payment order ${order.razorpayOrderId} created, but Razorpay Checkout script could not load.`);
            return;
          }

          const rzp = new RazorpayCtor({
            key: order.razorpayKeyId,
            amount: Math.round(Number(order.amount) * 100),
            currency: order.currency || 'INR',
            name: 'Nirai Digital Banking',
            description: description || `Account funding (${accountNumber})`,
            order_id: order.razorpayOrderId,
            prefill: email ? { email } : undefined,
            theme: { color: '#155e52' },
            handler: async (response: RazorpaySuccessResponse) => {
              setBusy(true);
              try {
                const verified = await bankingApiClient.verifyPayment({
                  razorpayOrderId: response.razorpay_order_id,
                  razorpayPaymentId: response.razorpay_payment_id,
                  razorpaySignature: response.razorpay_signature,
                });
                setError(false);
                setMessage(`Payment verified (${verified.razorpayPaymentId}). Funds credited to ${verified.accountNumber}.`);
                onRefresh();
                scheduleRefreshes();
              } catch (verifyErr) {
                setError(true);
                setMessage(verifyErr instanceof Error ? verifyErr.message : 'Payment signature verification failed.');
              } finally {
                setBusy(false);
              }
            },
            modal: {
              ondismiss: () => {
                setMessage(`Razorpay order ${order.razorpayOrderId} remains ${order.status}.`);
              },
            },
          });
          rzp.open();
          setMessage(`Razorpay Checkout opened for order ${order.razorpayOrderId}.`);
        }
      } else {
        const accountNumber = String(form.get('accountNumber') || '');
        const submitter = (event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement | null;
        const adminOp = submitter?.dataset.adminOp || 'block';
        if (adminOp === 'unblock') {
          await bankingApiClient.unblockAccount(accountNumber);
          setMessage(`Account ${accountNumber} has been unblocked.`);
        } else {
          await bankingApiClient.blockAccount(accountNumber);
          setMessage(`Account ${accountNumber} has been blocked.`);
        }
        formElement.reset(); onRefresh();
      }
    } catch (err) {
      setError(true); setMessage(err instanceof Error ? err.message : 'The request could not be completed.');
    } finally { setBusy(false); }
  }

  const inputStyle = { display: 'block', width: '100%', boxSizing: 'border-box' as const, padding: '10px 12px', border: '1px solid #d4ddd9', borderRadius: 8, marginTop: 6 };
  const labelStyle = { display: 'block', color: '#344640', fontSize: 13, fontWeight: 600 as const, marginBottom: 12 };
  const field = (name: string, label: string, type = 'text', required = true, min?: string) => <label key={name} style={labelStyle}>{label}<input name={name} type={type} required={required} min={min} step={type === 'number' ? '0.01' : undefined} style={inputStyle} /></label>;
  const select = (name: string, label: string, options: Array<[string, string]>) => <label key={name} style={labelStyle}>{label}<select name={name} required style={inputStyle}>{options.map(([value, text]) => <option value={value} key={value}>{text}</option>)}</select></label>;

  return <section aria-label="Banking actions" style={{ background: '#fff', border: '1px solid #e0e8e4', borderRadius: 14, padding: 20, marginBottom: 22, boxShadow: '0 4px 16px #193a3010' }}>
    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
      <div><h2 style={{ margin: '0 0 4px', fontSize: 18, color: '#183f35' }}>Banking actions</h2><p style={{ margin: 0, color: '#697a74', fontSize: 13 }}>Create accounts, make transfers, and fund accounts via Razorpay.</p></div>
      <div role="tablist" aria-label="Banking action" style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
        {([['account', 'New account'], ['transfer', 'Transfer'], ['payment', 'Payment order'], ...(claims.admin ? [['admin', 'Admin'] as const] : [])] as ReadonlyArray<readonly [Action, string]>).map(([key, title]) => <button key={key} type="button" role="tab" aria-selected={action === key} onClick={() => { setAction(key); setMessage(''); setPendingDemoOrder(null); }} style={{ border: action === key ? '1px solid #155e52' : '1px solid #d4ddd9', background: action === key ? '#eaf4f0' : 'white', color: '#155e52', borderRadius: 8, padding: '8px 12px', fontWeight: 700, cursor: 'pointer' }}>{title}</button>)}
      </div>
    </div>
    <form onSubmit={submit} style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(190px, 1fr))', alignItems: 'end', gap: '0 14px', marginTop: 18 }}>
      {action === 'account' ? <>
        {field('holder', 'Account holder name')}{field('phone', 'Phone number', 'tel')}
        {select('type', 'Account type', [['SAVINGS', 'Savings'], ['CURRENT', 'Current'], ['FIXED_DEPOSIT', 'Fixed deposit']])}
        {field('deposit', 'Initial deposit (INR)', 'number', true, '0.01')}
        <p style={{ color: '#697a74', fontSize: 12, margin: '0 0 16px' }}>Creates an account for {email || '(email unavailable)'} (up to one of each account type).</p>
      </> : action === 'transfer' ? <>
        <label key="sender" style={labelStyle}>From account
          <select
            name="sender"
            required
            value={selectedSender}
            onChange={(e) => setSelectedSender(e.target.value)}
            style={inputStyle}
          >
            {accounts.map((a) => (
              <option value={a.accountNumber} key={a.accountNumber}>{a.accountNumber} · {a.accountType}</option>
            ))}
          </select>
        </label>
        <label key="receiver" style={labelStyle}>To account number
          <input
            name="receiver"
            type="text"
            required
            placeholder="12-digit account number"
            value={receiverAccount}
            onChange={(e) => setReceiverAccount(e.target.value)}
            style={inputStyle}
          />
        </label>
        {field('amount', 'Amount (INR)', 'number', true, '0.01')}
        {field('description', 'Description', 'text', false)}
      </> : action === 'payment' ? <>
        {select('account', 'Account', accounts.map((a) => [a.accountNumber, `${a.accountNumber} · ${a.accountType}`]))}
        {field('amount', 'Amount (INR)', 'number', true, '0.01')}{field('description', 'Description', 'text', false)}
        <p style={{ color: '#183f35', background: '#eaf4f0', border: '1px solid #cce3da', borderRadius: 8, padding: '8px 10px', fontSize: 12, margin: '0 0 16px' }}>
          <strong>Razorpay Test Mode Hint:</strong> Select <strong>UPI</strong> in Checkout and enter <code style={{ fontWeight: 700 }}>success@razorpay</code> to test instant capture &amp; webhook settlement (when Razorpay is off, a local demo order settles below).
        </p>
      </> : <>
        {field('accountNumber', 'Account number')}
        <p style={{ color: '#697a74', fontSize: 12, margin: '0 0 16px' }}>Admin action. Block or unblock accounts for outgoing transfers.</p>
      </>}
      {action === 'admin' ? (
        <div style={{ display: 'flex', gap: 8 }}>
          <button disabled={busy} data-admin-op="block" type="submit" style={{ minHeight: 40, border: 0, borderRadius: 8, background: '#b42318', color: 'white', fontWeight: 700, padding: '10px 14px', cursor: busy ? 'wait' : 'pointer' }}>{busy ? 'Submitting…' : 'Block'}</button>
          <button disabled={busy} data-admin-op="unblock" type="submit" style={{ minHeight: 40, border: 0, borderRadius: 8, background: '#155e52', color: 'white', fontWeight: 700, padding: '10px 14px', cursor: busy ? 'wait' : 'pointer' }}>{busy ? 'Submitting…' : 'Unblock'}</button>
        </div>
      ) : (
        <button disabled={busy || (action !== 'account' && accounts.length === 0)} type="submit" style={{ minHeight: 40, border: 0, borderRadius: 8, background: '#155e52', color: 'white', fontWeight: 700, padding: '10px 16px', cursor: busy ? 'wait' : 'pointer' }}>{busy ? 'Submitting…' : action === 'account' ? 'Create account' : action === 'transfer' ? 'Submit transfer' : 'Create payment order'}</button>
      )}
    </form>
    {action === 'transfer' && quickRecipients.length > 0 && (
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', marginTop: 10 }}>
        <span style={{ fontSize: 12, color: '#697a74', fontWeight: 600 }}>Quick-pick recipient:</span>
        {quickRecipients.map((recipient) => (
          <button
            key={recipient.accountNumber}
            type="button"
            onClick={() => setReceiverAccount(recipient.accountNumber)}
            style={{
              border: receiverAccount === recipient.accountNumber ? '1px solid #155e52' : '1px solid #d4ddd9',
              background: receiverAccount === recipient.accountNumber ? '#eaf4f0' : '#f8faf9',
              color: '#183f35',
              borderRadius: 999,
              padding: '4px 10px',
              fontSize: 12,
              fontWeight: 600,
              cursor: 'pointer',
            }}
          >
            {recipient.label}
          </button>
        ))}
      </div>
    )}
    {pendingDemoOrder && (
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginTop: 12, alignItems: 'center' }}>
        <button type="button" disabled={busy} onClick={() => void settleDemoOrder('COMPLETED')} className="btn btn-primary btn-sm">
          Complete Demo Payment
        </button>
        <button type="button" disabled={busy} onClick={() => void settleDemoOrder('FAILED')} className="btn btn-danger-outline btn-sm">
          Simulate Failure
        </button>
      </div>
    )}
    {message && <p role="status" style={{ margin: '12px 0 0', color: error ? '#b42318' : '#16794b', fontSize: 13 }}>{message}</p>}
  </section>;
}
