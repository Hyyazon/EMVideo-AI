import type { UserLoginDTO, UserLoginVO, UserRegisterDTO } from '@/types/auth'
import { authenticatedClient, publicClient, requestData, requestVoid } from './http'

export function register(payload: UserRegisterDTO): Promise<void> {
  return requestVoid(publicClient, { method: 'POST', url: '/auth/register', data: payload })
}

export function login(payload: UserLoginDTO): Promise<UserLoginVO> {
  return requestData<UserLoginVO>(publicClient, { method: 'POST', url: '/auth/login', data: payload })
}

export function getCurrentUserId(): Promise<number> {
  return requestData<number>(authenticatedClient, { method: 'GET', url: '/auth/me' })
}
