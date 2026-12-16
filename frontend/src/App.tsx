import { lazy, Suspense, useMemo, useState } from 'react';
import { AuthScreen } from './components/AuthScreen';
import { PrototypeActions } from './components/PrototypeActions';
import { ErrorBoundary } from './components/ErrorBoundary';
import { MobileBottomNav } from './components/MobileBottomNav';
import { Sidebar } from './components/Sidebar';
import { ErrorState, PageSkeleton } from './components/StateViews';
import { TopHeader } from './components/TopHeader';
import { useBankingData } from './hooks/useBankingData';
import { useNavigation } from './hooks/useNavigation';
import { usePreferences } from './hooks/usePreferences';
import { clearAccessToken, getAccessToken } from './services/apiClient';

const OverviewPage = lazy(() => import('./pages/OverviewPage'));
const AccountsPage = lazy(() => import('./pages/AccountsPage'));
const TransactionsPage = lazy(() => import('./pages/TransactionsPage'));
const PaymentsPage = lazy(() => import('./pages/PaymentsPage'));
const LedgerPage = lazy(() => import('./pages/LedgerPage'));
const SettingsPage = lazy(() => import('./pages/SettingsPage'));

export function App() {
  const [hasToken, setHasToken] = useState(() => Boolean(getAccessToken()));
  const { route, params, navigate } = useNavigation();
  const {
    preferences,
    balancesHidden,
    sidebarCollapsed,
    savePreferences,
    resetPreferences,
    toggleBalancesHidden,
    toggleSidebarCollapsed,
  } = usePreferences();
  const {
    dataset,
    dataMode,
    trackedAccounts,
    loading,
    error,
    refresh,
    simulateError,
    switchToDemo,
    connectLiveApi,
    clearTrackedAccounts,
  } = useBankingData();

  const signedInEmail = useMemo(() => {
    if (!hasToken || dataMode !== 'api') return '';
    try {
      const token = getAccessToken();
      if (!token) return '';
      const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
      return typeof payload.sub === 'string' ? payload.sub : '';
    } catch {
      return '';
    }
  }, [hasToken, dataMode]);

  const effectivePreferences = useMemo(() => {
    if (dataMode !== 'api' || !signedInEmail) return preferences;
    const isDefaultDemoProfile =
      preferences.contactEmail === 'captain.vijayakanth@tnbank.demo' ||
      preferences.contactEmail === 'aarav.kulkarni@alderdemo.test';
    if (!isDefaultDemoProfile) return preferences;
    const primaryHolder = dataset?.accounts?.[0]?.accountHolderName || signedInEmail.split('@')[0];
    return {
      ...preferences,
      displayName: primaryHolder,
      contactEmail: signedInEmail,
    };
  }, [dataMode, signedInEmail, preferences, dataset?.accounts]);

  if (dataMode === 'api' && !hasToken) {
    return (
      <AuthScreen
        onAuthenticated={() => { setHasToken(true); void refresh(); }}
        onSwitchToDemo={switchToDemo}
      />
    );
  }

  const currency = (dataset?.source ?? dataMode) === 'api' ? 'INR' : 'USD';

  const renderPage = () => {
    if (error) {
      return (
        <ErrorState
          message={error}
          onRetry={refresh}
          secondaryActionLabel={dataMode === 'api' ? 'Switch to Demo Data' : undefined}
          onSecondaryAction={dataMode === 'api' ? switchToDemo : undefined}
        />
      );
    }
    if (!dataset) {
      return <PageSkeleton />;
    }

    switch (route) {
      case 'accounts':
        return (
          <AccountsPage
            accounts={dataset.accounts}
            transactions={dataset.transactions}
            balancesHidden={balancesHidden}
            preferences={effectivePreferences}
            currency={currency}
            initialSelectedAccount={params.get('selected') || undefined}
            onNavigate={navigate}
          />
        );
      case 'transactions':
        return (
          <TransactionsPage
            accounts={dataset.accounts}
            transactions={dataset.transactions}
            balancesHidden={balancesHidden}
            preferences={effectivePreferences}
            currency={currency}
            canVerifyOtp={dataMode === 'api'}
            onTransactionUpdated={refresh}
            initialSearch={params.get('q') || ''}
            initialAccount={params.get('account') || 'ALL'}
          />
        );
      case 'payments':
        return (
          <PaymentsPage
            accounts={dataset.accounts}
            payments={dataset.payments}
            balancesHidden={balancesHidden}
            preferences={effectivePreferences}
            currency={currency}
            canSettleDemo={dataMode === 'api'}
            onPaymentUpdated={refresh}
          />
        );
      case 'ledger':
        return (
          <LedgerPage
            accounts={dataset.accounts}
            balancesHidden={balancesHidden}
            preferences={effectivePreferences}
            currency={currency}
            isLiveApi={dataMode === 'api'}
            onLedgerMutated={refresh}
            onConnectLiveApi={() => connectLiveApi(trackedAccounts)}
          />
        );
      case 'settings':
        return (
          <SettingsPage
            accounts={dataset.accounts}
            preferences={effectivePreferences}
            dataSource={dataset.source}
            trackedAccounts={trackedAccounts}
            onSavePreferences={savePreferences}
            onResetPreferences={resetPreferences}
            onConnectLiveApi={connectLiveApi}
            onSwitchToDemo={switchToDemo}
            onSimulateError={simulateError}
          />
        );
      case 'overview':
      default:
        return (
          <OverviewPage
            accounts={dataset.accounts}
            transactions={dataset.transactions}
            payments={dataset.payments}
            balancesHidden={balancesHidden}
            preferences={effectivePreferences}
            currency={currency}
            canVerifyOtp={dataMode === 'api'}
            canSettleDemo={dataMode === 'api'}
            onTransactionUpdated={refresh}
            onToggleBalances={toggleBalancesHidden}
            onNavigate={navigate}
          />
        );
    }
  };

  return (
    <div className="app-shell">
      <Sidebar
        activeRoute={route}
        collapsed={sidebarCollapsed}
        dataSource={dataset?.source ?? dataMode}
        preferences={effectivePreferences}
        onNavigate={(target) => navigate(target)}
        onToggleCollapse={toggleSidebarCollapsed}
      />

      <div className="main-wrapper">
        <TopHeader
          activeRoute={route}
          preferences={effectivePreferences}
          balancesHidden={balancesHidden}
          dataSource={dataset?.source ?? dataMode}
          loading={loading}
          onToggleBalances={toggleBalancesHidden}
          onRefresh={refresh}
          onNavigate={navigate}
          onSignOut={dataMode === 'api' ? () => { clearAccessToken(); clearTrackedAccounts(); setHasToken(false); } : undefined}
        />

        <main className="page-content">
          {dataMode === 'api' && hasToken && route !== 'ledger' && route !== 'settings' && (
            <PrototypeActions
              accounts={dataset?.accounts ?? []}
              onRefresh={refresh}
              onAccountsChanged={connectLiveApi}
            />
          )}
          <ErrorBoundary onReset={refresh}>
            <Suspense fallback={<PageSkeleton />}>{renderPage()}</Suspense>
          </ErrorBoundary>
        </main>

        <footer className="page-footer-note">
          <span>
            Nirai Digital Banking ·{' '}
            {dataMode === 'api'
              ? 'Connected to Spring Boot API Gateway (:8080)'
              : 'Demonstration UI aligned with account_db, transaction_db & payment_db'}
          </span>
          <span>
            {dataMode === 'api'
              ? 'Live API mode backed by account_db, transaction_db & payment_db.'
              : 'No real banking transactions are executed in demonstration mode.'}
          </span>
        </footer>
      </div>

      <MobileBottomNav activeRoute={route} onNavigate={(target) => navigate(target)} />
    </div>
  );
}

export default App;
