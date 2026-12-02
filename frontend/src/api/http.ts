import axios from 'axios'
import type { AxiosInstance, AxiosRequestConfig, AxiosResponse } from 'axios'
import type { Result } from '@/types/common'

const clientOptions: AxiosRequestConfig = {
  baseURL: '/api',
  allowAbsoluteUrls: false,
  timeout: 30_000,
}

export const publicClient: AxiosInstance = axios.create(clientOptions)
export const authenticatedClient: AxiosInstance = axios.create(clientOptions)

interface AuthenticationHandlers {
  getToken: () => string | null
  onUnauthorized: () => void
}

export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number | null,
    readonly code: number | null,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

export function installAuthentication(handlers: AuthenticationHandlers): void {
  authenticatedClient.interceptors.request.use((config) => {
    const token = handlers.getToken()
    if (token) {
      config.headers.set('Authorization', `Bearer ${token}`)
    }
    return config
  })

  authenticatedClient.interceptors.response.use(undefined, (error: unknown) => {
    if (axios.isAxiosError<unknown, unknown>(error) && error.response?.status === 401) {
      const token = handlers.getToken()
      const sentAuthorization = error.config?.headers.get('Authorization')
      // 迟到的旧请求不能清掉后来登录的会话，同一会话也只失效一次。
      if (token && sentAuthorization === `Bearer ${token}`) {
        handlers.onUnauthorized()
      }
    }
    return Promise.reject(error)
  })
}

function isResult(value: unknown): value is Result<unknown> {
  return typeof value === 'object'
    && value !== null
    && 'code' in value
    && typeof value.code === 'number'
    && 'message' in value
    && typeof value.message === 'string'
    && 'data' in value
}

function normalizeError(error: unknown): ApiError {
  if (!axios.isAxiosError<unknown, unknown>(error)) {
    return new ApiError('请求初始化失败，请刷新后重试。', null, null)
  }

  const status = error.response?.status ?? null
  const body = error.response?.data
  if (isResult(body) && body.code !== 200) {
    return new ApiError(body.message, status, body.code)
  }
  if (status === 401) {
    return new ApiError('会话无效，请重新登录。', status, null)
  }
  if (status === 403) {
    return new ApiError('没有权限执行此操作。', status, null)
  }
  if (status === 404) {
    return new ApiError('请求的资源不存在。', status, null)
  }
  if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') {
    return new ApiError('请求超时，请确认操作结果后重试。', status, null)
  }
  if (status === null || status >= 500) {
    return new ApiError('暂时无法连接服务，请稍后再试。', status, null)
  }
  return new ApiError('请求失败，请检查输入后重试。', status, null)
}

async function requestResult<T>(
  client: AxiosInstance,
  config: AxiosRequestConfig<unknown>,
): Promise<Result<T>> {
  let response: AxiosResponse<Result<T>>
  try {
    response = await client.request<Result<T>>(config)
  } catch (error) {
    throw normalizeError(error)
  }

  if (!isResult(response.data)) {
    throw new ApiError('服务响应格式不正确。', response.status, null)
  }
  if (response.data.code !== 200) {
    throw new ApiError(response.data.message, response.status, response.data.code)
  }
  return response.data
}

export async function requestData<T>(
  client: AxiosInstance,
  config: AxiosRequestConfig<unknown>,
): Promise<T> {
  const result = await requestResult<T>(client, config)
  if (result.data === null || result.data === undefined) {
    throw new ApiError('服务响应缺少数据。', null, result.code)
  }
  return result.data
}

export async function requestVoid(client: AxiosInstance, config: AxiosRequestConfig<unknown>): Promise<void> {
  await requestResult<null>(client, config)
}
