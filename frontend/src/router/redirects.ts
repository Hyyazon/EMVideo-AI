import type { RouteLocationRaw, Router } from 'vue-router'

type LoginNotice = 'expired' | 'forbidden' | 'unavailable'

export function loginLocation(redirect: string, notice: LoginNotice | null): RouteLocationRaw {
  return { name: 'login', query: { redirect, reason: notice ?? undefined }, replace: true }
}

export function postLoginLocation(router: Router, redirect: unknown): RouteLocationRaw {
  if (typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//') && !redirect.includes('\\')) {
    const target = router.resolve(redirect)
    if (target.meta.requiresAuth) {
      return target.fullPath
    }
  }
  return { name: 'videos' }
}
