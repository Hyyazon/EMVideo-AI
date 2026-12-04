import { createRouter, createWebHistory } from 'vue-router'
import type { Router } from 'vue-router'
import { ApiError } from '@/api/http'
import type { useAuthStore } from '@/stores/auth'
import { loginLocation, postLoginLocation } from './redirects'

declare module 'vue-router' {
  interface RouteMeta {
    requiresAuth?: boolean
    guestOnly?: boolean
  }
}

export function createAppRouter(auth: ReturnType<typeof useAuthStore>): Router {
  const router = createRouter({
    history: createWebHistory(import.meta.env.BASE_URL),
    routes: [
      { path: '/login', name: 'login', component: () => import('@/views/LoginView.vue'), meta: { guestOnly: true } },
      { path: '/register', name: 'register', component: () => import('@/views/RegisterView.vue'), meta: { guestOnly: true } },
      {
        path: '/',
        component: () => import('@/layouts/WorkspaceLayout.vue'),
        meta: { requiresAuth: true },
        children: [
          { path: '', redirect: { name: 'videos' } },
          {
            path: 'videos',
            name: 'videos',
            component: () => import('@/views/VideoLibraryView.vue'),
          },
          { path: 'videos/:id', name: 'video-detail', component: () => import('@/views/VideoDetailView.vue'), props: true },
          {
            path: 'analysis/tasks/:taskId',
            name: 'analysis-task-detail',
            component: () => import('@/views/AnalysisTaskDetailView.vue'),
            props: true,
          },
          {
            path: 'analysis/history',
            name: 'analysis-history',
            component: () => import('@/views/AnalysisHistoryView.vue'),
          },
        ],
      },
      { path: '/:pathMatch(.*)*', redirect: { name: 'videos' } },
    ],
  })

  router.beforeEach(async (to) => {
    if (to.meta.guestOnly && auth.isVerified) {
      return postLoginLocation(router, to.query.redirect)
    }
    if (!to.meta.requiresAuth) {
      return true
    }
    if (!auth.token) {
      return loginLocation(to.fullPath, null)
    }
    try {
      return await auth.validateSession() || loginLocation(to.fullPath, 'expired')
    } catch (error) {
      if (!(error instanceof ApiError)) {
        throw error
      }
      if (error.status === 401) {
        return loginLocation(to.fullPath, 'expired')
      }
      if (error.status === 403) {
        return loginLocation(to.fullPath, 'forbidden')
      }
      return loginLocation(to.fullPath, 'unavailable')
    }
  })

  return router
}
