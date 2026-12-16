import { useCallback, useEffect, useState } from 'react';
import type { AppRoute } from '../types/banking';

export interface RouteState {
  route: AppRoute;
  params: URLSearchParams;
}

const VALID_ROUTES = new Set<AppRoute>([
  'overview',
  'accounts',
  'transactions',
  'payments',
  'ledger',
  'settings',
]);

function parseHash(): RouteState {
  const rawHash = window.location.hash.replace(/^#\/?/, '');
  const [pathPart, queryPart] = rawHash.split('?');
  const segment = (pathPart || 'overview').toLowerCase() as AppRoute;
  const route: AppRoute = VALID_ROUTES.has(segment) ? segment : 'overview';
  return {
    route,
    params: new URLSearchParams(queryPart || ''),
  };
}

export function buildHashUrl(route: AppRoute, params?: Record<string, string | undefined>): string {
  const path = route === 'overview' ? '#/' : `#/${route}`;
  if (!params) {
    return path;
  }
  const search = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value && value.trim()) {
      search.set(key, value.trim());
    }
  });
  const qs = search.toString();
  return qs ? `${path}?${qs}` : path;
}

export function useNavigation() {
  const [state, setState] = useState<RouteState>(() => parseHash());

  useEffect(() => {
    const onHashChange = () => {
      setState(parseHash());
    };
    window.addEventListener('hashchange', onHashChange);
    return () => {
      window.removeEventListener('hashchange', onHashChange);
    };
  }, []);

  const navigate = useCallback(
    (route: AppRoute, params?: Record<string, string | undefined>) => {
      const target = buildHashUrl(route, params);
      if (window.location.hash !== target) {
        window.location.hash = target;
      } else {
        setState(parseHash());
      }
      window.scrollTo({ top: 0, behavior: 'smooth' });
    },
    []
  );

  return {
    route: state.route,
    params: state.params,
    navigate,
  };
}
