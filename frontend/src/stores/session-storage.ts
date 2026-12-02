import type { UserLoginVO } from '@/types/auth'

const sessionKey = 'emvideo-ai.session'

export function isSession(value: unknown): value is UserLoginVO {
  return typeof value === 'object'
    && value !== null
    && 'token' in value
    && typeof value.token === 'string'
    && value.token.length > 0
    && 'userId' in value
    && typeof value.userId === 'number'
    && Number.isSafeInteger(value.userId)
    && value.userId > 0
    && 'username' in value
    && typeof value.username === 'string'
    && value.username.length > 0
}

export function readSession(): UserLoginVO | null {
  const stored = sessionStorage.getItem(sessionKey)
  if (stored === null) {
    return null
  }

  try {
    const value: unknown = JSON.parse(stored)
    if (isSession(value)) {
      return value
    }
  } catch (error) {
    if (!(error instanceof SyntaxError)) {
      throw error
    }
  }

  // 本地旧数据无法还原为会话时，直接移除，避免发送无效凭据。
  removeSession()
  return null
}

export function saveSession(session: UserLoginVO): void {
  sessionStorage.setItem(sessionKey, JSON.stringify({
    token: session.token,
    userId: session.userId,
    username: session.username,
  }))
}

export function removeSession(): void {
  sessionStorage.removeItem(sessionKey)
}
