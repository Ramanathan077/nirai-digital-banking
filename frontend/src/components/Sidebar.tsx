import { PanelLeftClose, PanelLeftOpen } from 'lucide-react';
import type { AppRoute, UserPreferences } from '../types/banking';
import { getInitials } from '../utils/formatters';
import { BrandLogo } from './BrandLogo';
import { NAV_ITEMS } from './navItems';

interface SidebarProps {
  activeRoute: AppRoute;
  collapsed: boolean;
  dataSource: 'demo' | 'api';
  preferences: UserPreferences;
  onNavigate: (route: AppRoute) => void;
  onToggleCollapse: () => void;
}

export function Sidebar({
  activeRoute,
  collapsed,
  dataSource,
  preferences,
  onNavigate,
  onToggleCollapse,
}: SidebarProps) {
  const primaryItems = NAV_ITEMS.filter((item) => item.section === 'primary');
  const secondaryItems = NAV_ITEMS.filter((item) => item.section === 'secondary');

  return (
    <aside
      className={`sidebar${collapsed ? ' is-collapsed' : ''}`}
      aria-label="Primary navigation"
    >
      <div className="sidebar-header">
        <button
          type="button"
          className="brand-link"
          onClick={() => onNavigate('overview')}
          aria-label="Go to Overview"
          title="Nirai Digital Banking"
        >
          <BrandLogo />
          {!collapsed ? (
            <div className="brand-text">
              <span className="brand-name">Nirai</span>
              <span className="brand-subtitle">Digital Banking</span>
            </div>
          ) : null}
        </button>

        <button
          type="button"
          className="sidebar-collapse-btn"
          onClick={onToggleCollapse}
          aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        >
          {collapsed ? <PanelLeftOpen size={18} /> : <PanelLeftClose size={18} />}
        </button>
      </div>

      <nav className="sidebar-nav">
        {primaryItems.map((item) => {
          const Icon = item.icon;
          const isActive = activeRoute === item.id;
          return (
            <button
              key={item.id}
              type="button"
              className={`nav-item${isActive ? ' is-active' : ''}`}
              onClick={() => onNavigate(item.id)}
              aria-current={isActive ? 'page' : undefined}
              title={collapsed ? item.label : undefined}
            >
              <Icon size={18} strokeWidth={isActive ? 2.2 : 1.9} />
              {!collapsed ? <span>{item.label}</span> : null}
            </button>
          );
        })}

        <div className="sidebar-divider" role="separator" />

        {secondaryItems.map((item) => {
          const Icon = item.icon;
          const isActive = activeRoute === item.id;
          return (
            <button
              key={item.id}
              type="button"
              className={`nav-item${isActive ? ' is-active' : ''}`}
              onClick={() => onNavigate(item.id)}
              aria-current={isActive ? 'page' : undefined}
              title={collapsed ? item.label : undefined}
            >
              <Icon size={18} strokeWidth={isActive ? 2.2 : 1.9} />
              {!collapsed ? <span>{item.label}</span> : null}
            </button>
          );
        })}
      </nav>

      <div className="sidebar-footer">
        <button
          type="button"
          className="sidebar-profile-btn"
          onClick={() => onNavigate('settings')}
          title={collapsed ? preferences.displayName : undefined}
        >
          <div className="avatar-circle">{getInitials(preferences.displayName)}</div>
          {!collapsed ? (
            <div className="profile-meta">
              <span className="profile-name truncate">{preferences.displayName}</span>
              <span className="profile-role truncate">
                {dataSource === 'api' ? 'Live Account' : 'Demo Account Holder'}
              </span>
            </div>
          ) : null}
        </button>
      </div>
    </aside>
  );
}
