import { useCallback, useEffect, useRef, useState } from 'react';
import { getAccessToken, getEnvDataSource } from '../services/apiClient';
import { loadBankingDataset } from '../services/bankingRepository';
import type { BankingDataset } from '../types/banking';

const DATA_MODE_STORAGE_KEY = 'nirai.dataMode.v1';
const TRACKED_ACCOUNTS_STORAGE_KEY = 'nirai.trackedAccounts.v1';

function readStoredMode(): 'demo' | 'api' {
  try {
    const saved = window.localStorage.getItem(DATA_MODE_STORAGE_KEY);
    if (saved === 'api' || saved === 'demo') {
      return saved;
    }
  } catch {
    // Ignore storage errors
  }
  return getEnvDataSource();
}

function readStoredTrackedAccounts(): string[] {
  try {
    const raw = window.localStorage.getItem(TRACKED_ACCOUNTS_STORAGE_KEY);
    if (!raw) {
      return [];
    }
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.filter((item): item is string => typeof item === 'string') : [];
  } catch {
    return [];
  }
}

export function useBankingData() {
  const [dataMode, setDataMode] = useState<'demo' | 'api'>(() => readStoredMode());
  const [trackedAccounts, setTrackedAccounts] = useState<string[]>(() => readStoredTrackedAccounts());
  const [dataset, setDataset] = useState<BankingDataset | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [error, setError] = useState<string | null>(null);
  const activeController = useRef<AbortController | null>(null);

  const fetchData = useCallback(
    async (options?: {
      mode?: 'demo' | 'api';
      accounts?: string[];
      delayMs?: number;
      simulateError?: boolean;
    }) => {
      activeController.current?.abort();
      const controller = new AbortController();
      activeController.current = controller;

      const targetMode = options?.mode ?? dataMode;
      const targetAccounts = options?.accounts ?? trackedAccounts;

      if (targetMode === 'api' && !getAccessToken()) {
        setLoading(false);
        setError(null);
        return;
      }

      setLoading(true);
      setError(null);

      try {
        const result = await loadBankingDataset({
          mode: targetMode,
          trackedAccountNumbers: targetAccounts,
          delayMs: options?.delayMs ?? (targetMode === 'demo' ? 80 : 0),
          simulateError: options?.simulateError,
          signal: controller.signal,
        });
        if (!controller.signal.aborted) {
          setDataset(result);
          setLoading(false);
        }
      } catch (err) {
        if (err instanceof DOMException && err.name === 'AbortError') {
          return;
        }
        const message =
          err instanceof Error ? err.message : 'Unable to load banking data.';
        setError(message);
        setLoading(false);
      }
    },
    [dataMode, trackedAccounts]
  );

  useEffect(() => {
    void fetchData();
    return () => {
      activeController.current?.abort();
    };
  }, [fetchData]);

  const switchToDemo = useCallback(() => {
    setDataMode('demo');
    try {
      window.localStorage.setItem(DATA_MODE_STORAGE_KEY, 'demo');
    } catch {
      // Ignore storage errors
    }
    void fetchData({ mode: 'demo', delayMs: 80 });
  }, [fetchData]);

  const connectLiveApi = useCallback(
    (accounts: string[]) => {
      const cleaned = accounts.map((a) => a.trim()).filter(Boolean);
      setTrackedAccounts(cleaned);
      setDataMode('api');
      try {
        window.localStorage.setItem(TRACKED_ACCOUNTS_STORAGE_KEY, JSON.stringify(cleaned));
        window.localStorage.setItem(DATA_MODE_STORAGE_KEY, 'api');
      } catch {
        // Ignore storage errors
      }
      void fetchData({ mode: 'api', accounts: cleaned, delayMs: 0 });
    },
    [fetchData]
  );

  const refresh = useCallback(() => {
    void fetchData({ delayMs: dataMode === 'demo' ? 160 : 0 });
  }, [fetchData, dataMode]);

  const simulateError = useCallback(() => {
    void fetchData({ delayMs: 140, simulateError: true });
  }, [fetchData]);

  const clearTrackedAccounts = useCallback(() => {
    setTrackedAccounts([]);
    setDataset(null);
    try {
      window.localStorage.removeItem(TRACKED_ACCOUNTS_STORAGE_KEY);
    } catch {
      // Ignore storage errors
    }
  }, []);

  return {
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
  };
}
