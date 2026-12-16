import {
  ArrowLeftRight,
  CreditCard,
  LayoutDashboard,
  Scale,
  Settings,
  Wallet,
  type LucideIcon,
} from 'lucide-react';
import type { AppRoute } from '../types/banking';

export interface NavItemConfig {
  id: AppRoute;
  label: string;
  mobileLabel: string;
  subtitle: string;
  icon: LucideIcon;
  section: 'primary' | 'secondary';
}

export const NAV_ITEMS: NavItemConfig[] = [
  {
    id: 'overview',
    label: 'Overview',
    mobileLabel: 'Overview',
    subtitle: 'Summary across accounts, transfers, and settlements',
    icon: LayoutDashboard,
    section: 'primary',
  },
  {
    id: 'accounts',
    label: 'Accounts',
    mobileLabel: 'Accounts',
    subtitle: 'Active balances, limits, and account details',
    icon: Wallet,
    section: 'primary',
  },
  {
    id: 'transactions',
    label: 'Transactions',
    mobileLabel: 'Activity',
    subtitle: 'Transfer ledger, verification statuses, and history',
    icon: ArrowLeftRight,
    section: 'primary',
  },
  {
    id: 'payments',
    label: 'Payments',
    mobileLabel: 'Payments',
    subtitle: 'External gateway orders and settlement records',
    icon: CreditCard,
    section: 'primary',
  },
  {
    id: 'ledger',
    label: 'Ledger & Lab',
    mobileLabel: 'Ledger',
    subtitle: 'Double-entry trial balance, 3-way reconciliation, and chaos proofs',
    icon: Scale,
    section: 'primary',
  },
  {
    id: 'settings',
    label: 'Settings',
    mobileLabel: 'Settings',
    subtitle: 'Profile details and local display preferences',
    icon: Settings,
    section: 'secondary',
  },
];

export function getNavMeta(route: AppRoute): NavItemConfig {
  return NAV_ITEMS.find((item) => item.id === route) ?? NAV_ITEMS[0];
}
