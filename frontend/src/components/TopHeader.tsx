import {
  ChevronDown,
  Eye,
  EyeOff,
  RefreshCw,
  Search,
  Settings,
  User,
} from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import type { AppRoute, UserPreferences } from '../types/banking';
import { getInitials } from '../utils/formatters';
import { BrandLogo } from './BrandLogo';
import { getNavMeta } from './navItems';

interface TopHeaderProps {
  activeRoute: AppRoute;
  preferences: UserPreferences;
  balancesHidden: boolean;
  dataSource: 'demo' | 'api';
  loading: boolean;
  onToggleBalances: () => void;
  onRefresh: () => void;
  onNavigate: (route: AppRoute, params?: Record<string, string | undefined>) => void;
  onSignOut?: () => void;
}

export function TopHeader({
  activeRoute,
  preferences,
  balancesHidden,
  dataSource,
  loading,
  onToggleBalances,
  onRefresh,
  onNavigate,
  onSignOut,
}: TopHeaderProps) {
  const navMeta = getNavMeta(activeRoute);
  const [searchTerm, setSearchTerm] = useState('');
  const [menuOpen, setMenuOpen] = useState(false);
  const searchRef = useRef<HTMLInputElement>(null);
  const dropdownRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const handleGlobalKey = (event: KeyboardEvent) => {
      if (
        event.key === '/' &&
        !(event.target instanceof HTMLInputElement) &&
        !(event.target instanceof HTMLTextAreaElement) &&
        !(event.target instanceof HTMLSelectElement)
      ) {
        event.preventDefault();
        searchRef.current?.focus();
      } else if (event.key === 'Escape' && menuOpen) {
        setMenuOpen(false);
      }
    };

    const handleClickOutside = (event: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        setMenuOpen(false);
      }
    };

    window.addEventListener('keydown', handleGlobalKey);
    document.addEventListener('mousedown', handleClickOutside);
    return () => {
      window.removeEventListener('keydown', handleGlobalKey);
      document.removeEventListener('mousedown', handleClickOutside);
    };
  }, [menuOpen]);

  const handleSearchSubmit = (event: FormEvent) => {
    event.preventDefault();
    const q = searchTerm.trim();
    if (!q) {
      return;
    }
    onNavigate('transactions', { q });
    setSearchTerm('');
    searchRef.current?.blur();
  };

  return (
    <header className="top-header">
      <div className="header-left">
        <div className="mobile-brand">
          <BrandLogo />
        </div>
        <div className="page-heading-wrap">
          <div className="breadcrumb-line">
            <span>Nirai</span>
            <span>/</span>
            <span>{navMeta.label}</span>
          </div>
          <h1 className="page-title">{navMeta.label}</h1>
        </div>
      </div>

      <div className="header-actions">
        <form className="header-search" onSubmit={handleSearchSubmit} role="search">
          <Search size={15} className="header-search-icon" aria-hidden="true" />
          <input
            ref={searchRef}
            type="search"
            className="header-search-input"
            placeholder="Search transactions..."
            value={searchTerm}
            onChange={(e) => setSearchTerm(e.target.value)}
            aria-label="Quick search transactions"
          />
          <span className="header-kbd" aria-hidden="true">
            /
          </span>
        </form>

        <button
          type="button"
          className="icon-btn header-search-trigger"
          onClick={() => onNavigate('transactions')}
          aria-label="Search transactions"
          title="Search transactions"
        >
          <Search size={16} />
        </button>

        <button
          type="button"
          className="demo-pill"
          onClick={() => onNavigate('settings')}
          title="Running on isolated schema-aligned demonstration data"
        >
          <span className="demo-dot" aria-hidden="true" />
          <span>
            {dataSource === 'demo' ? 'Demo' : 'API'}
            <span className="demo-pill-text-extra">
              {dataSource === 'demo' ? ' Data' : ' Connected'}
            </span>
          </span>
          <span className="demo-pill-text-desktop">
            {dataSource === 'demo' ? '· Preview' : '· Live'}
          </span>
        </button>

        <button
          type="button"
          className="icon-btn"
          onClick={onToggleBalances}
          aria-label={balancesHidden ? 'Show balances' : 'Hide balances'}
          title={balancesHidden ? 'Show balances' : 'Hide balances'}
        >
          {balancesHidden ? <Eye size={16} /> : <EyeOff size={16} />}
        </button>

        <button
          type="button"
          className="icon-btn header-refresh-btn"
          onClick={onRefresh}
          disabled={loading}
          aria-label="Refresh dashboard data"
          title="Refresh view"
        >
          <RefreshCw size={16} />
        </button>

        <div className="dropdown-anchor" ref={dropdownRef}>
          <button
            type="button"
            className="profile-trigger"
            onClick={() => setMenuOpen((prev) => !prev)}
            aria-expanded={menuOpen}
            aria-haspopup="menu"
          >
            <div className="avatar-circle" style={{ width: 28, height: 28 }}>
              {getInitials(preferences.displayName)}
            </div>
            <span className="profile-trigger-name">{preferences.displayName.split(' ')[0]}</span>
            <ChevronDown
              size={14}
              color="var(--color-text-secondary)"
              className="profile-trigger-chevron"
            />
          </button>

          {menuOpen ? (
            <div className="dropdown-menu" role="menu">
              <div className="dropdown-header">
                <div className="profile-name truncate">{preferences.displayName}</div>
                <div className="profile-role truncate">{preferences.contactEmail}</div>
              </div>
              <button
                type="button"
                className="dropdown-item"
                role="menuitem"
                onClick={() => {
                  setMenuOpen(false);
                  onNavigate('accounts');
                }}
              >
                <User size={15} />
                <span>Account Overview</span>
              </button>
              <button
                type="button"
                className="dropdown-item"
                role="menuitem"
                onClick={() => {
                  setMenuOpen(false);
                  onRefresh();
                }}
              >
                <RefreshCw size={15} />
                <span>Refresh View</span>
              </button>
              <button
                type="button"
                className="dropdown-item"
                role="menuitem"
                onClick={() => {
                  setMenuOpen(false);
                  onNavigate('settings');
                }}
              >
                <Settings size={15} />
                <span>Preferences &amp; Settings</span>
              </button>
              {onSignOut ? <button type="button" className="dropdown-item" role="menuitem" onClick={() => { setMenuOpen(false); onSignOut(); }}>
                <span>Sign out</span>
              </button> : null}
            </div>
          ) : null}
        </div>
      </div>
    </header>
  );
}
