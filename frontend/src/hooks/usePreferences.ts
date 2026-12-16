import { useCallback, useState } from 'react';
import { DEFAULT_USER_PREFERENCES } from '../data/mockBankingData';
import type { UserPreferences } from '../types/banking';

const PREFS_STORAGE_KEY = 'nirai.preferences.v1';
const SIDEBAR_STORAGE_KEY = 'nirai.sidebarCollapsed.v1';

function readStoredPreferences(): UserPreferences {
  try {
    const raw = window.localStorage.getItem(PREFS_STORAGE_KEY);
    if (!raw) {
      return DEFAULT_USER_PREFERENCES;
    }
    const parsed = JSON.parse(raw) as Partial<UserPreferences>;
    return {
      ...DEFAULT_USER_PREFERENCES,
      ...parsed,
    };
  } catch {
    return DEFAULT_USER_PREFERENCES;
  }
}

function readSidebarState(): boolean {
  try {
    return window.localStorage.getItem(SIDEBAR_STORAGE_KEY) === 'true';
  } catch {
    return false;
  }
}

export function usePreferences() {
  const [preferences, setPreferences] = useState<UserPreferences>(() => readStoredPreferences());
  const [balancesHidden, setBalancesHidden] = useState<boolean>(
    () => readStoredPreferences().hideBalancesOnLoad
  );
  const [sidebarCollapsed, setSidebarCollapsed] = useState<boolean>(() => readSidebarState());

  const savePreferences = useCallback((next: UserPreferences) => {
    setPreferences(next);
    setBalancesHidden(next.hideBalancesOnLoad);
    try {
      window.localStorage.setItem(PREFS_STORAGE_KEY, JSON.stringify(next));
    } catch {
      // Ignore storage quota / privacy mode errors
    }
  }, []);

  const resetPreferences = useCallback(() => {
    setPreferences(DEFAULT_USER_PREFERENCES);
    setBalancesHidden(DEFAULT_USER_PREFERENCES.hideBalancesOnLoad);
    try {
      window.localStorage.removeItem(PREFS_STORAGE_KEY);
    } catch {
      // Ignore storage errors
    }
  }, []);

  const toggleBalancesHidden = useCallback(() => {
    setBalancesHidden((prev) => !prev);
  }, []);

  const toggleSidebarCollapsed = useCallback(() => {
    setSidebarCollapsed((prev) => {
      const next = !prev;
      try {
        window.localStorage.setItem(SIDEBAR_STORAGE_KEY, String(next));
      } catch {
        // Ignore storage errors
      }
      return next;
    });
  }, []);

  return {
    preferences,
    balancesHidden,
    sidebarCollapsed,
    savePreferences,
    resetPreferences,
    toggleBalancesHidden,
    toggleSidebarCollapsed,
  };
}
