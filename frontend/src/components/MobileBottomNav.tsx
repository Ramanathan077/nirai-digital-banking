import type { AppRoute } from '../types/banking';
import { NAV_ITEMS } from './navItems';

interface MobileBottomNavProps {
  activeRoute: AppRoute;
  onNavigate: (route: AppRoute) => void;
}

export function MobileBottomNav({ activeRoute, onNavigate }: MobileBottomNavProps) {
  return (
    <nav className="mobile-bottom-nav" aria-label="Mobile navigation">
      {NAV_ITEMS.map((item) => {
        const Icon = item.icon;
        const isActive = activeRoute === item.id;
        return (
          <button
            key={item.id}
            type="button"
            className={`mobile-nav-item${isActive ? ' is-active' : ''}`}
            onClick={() => onNavigate(item.id)}
            aria-current={isActive ? 'page' : undefined}
          >
            <Icon size={18} strokeWidth={isActive ? 2.2 : 1.85} />
            <span>{item.mobileLabel}</span>
          </button>
        );
      })}
    </nav>
  );
}
