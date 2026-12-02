import { defineStore } from 'pinia'
import { computed, ref, shallowRef } from 'vue'
import { getCurrentUserId, login } from '@/api/auth'
import { ApiError } from '@/api/http'
import type { UserLoginDTO, UserLoginVO } from '@/types/auth'
import { isSession, readSession, removeSession, saveSession } from './session-storage'

interface PendingSessionCheck {
  token: string
  result: Promise<boolean>
}

export const useAuthStore = defineStore('auth', () => {
  const session = shallowRef<UserLoginVO | null>(null)
  const verifiedToken = ref<string | null>(null)
  const token = computed(() => session.value?.token ?? null)
  const userId = computed(() => session.value?.userId ?? null)
  const username = computed(() => session.value?.username ?? null)
  const isVerified = computed(() => token.value !== null && token.value === verifiedToken.value)
  let pendingCheck: PendingSessionCheck | null = null

  function restoreSession(): void {
    session.value = readSession()
    verifiedToken.value = null
    pendingCheck = null
  }

  function clearSession(): void {
    session.value = null
    verifiedToken.value = null
    pendingCheck = null
    removeSession()
  }

  async function signIn(credentials: UserLoginDTO): Promise<void> {
    const loggedIn = await login(credentials)
    if (!isSession(loggedIn)) {
      throw new ApiError('登录响应缺少有效的用户信息。', 200, 200)
    }

    saveSession(loggedIn)
    session.value = loggedIn
    verifiedToken.value = loggedIn.token
    pendingCheck = null
  }

  async function checkSession(active: UserLoginVO): Promise<boolean> {
    const actualUserId = await getCurrentUserId()
    if (session.value !== active) {
      return false
    }
    if (active.userId !== actualUserId) {
      clearSession()
      throw new ApiError('本地用户信息与当前会话不匹配，请重新登录。', 401, null)
    }

    verifiedToken.value = active.token
    return true
  }

  function validateSession(): Promise<boolean> {
    const active = session.value
    if (!active) {
      return Promise.resolve(false)
    }
    if (isVerified.value) {
      return Promise.resolve(true)
    }
    if (pendingCheck?.token === active.token) {
      return pendingCheck.result
    }

    const result: Promise<boolean> = checkSession(active).finally(() => {
      if (pendingCheck?.result === result) {
        pendingCheck = null
      }
    })
    pendingCheck = { token: active.token, result }
    return result
  }

  return { session, token, userId, username, isVerified, restoreSession, clearSession, signIn, validateSession }
})
