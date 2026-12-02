export interface Result<T> {
  code: number
  message: string
  data: T | null
}

export interface PageResult<T> {
  total: number
  current: number
  size: number
  records: T[]
}

// 对应后端 LocalDateTime，响应不包含时区偏移。
export type LocalDateTimeString = string
