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

// 对应后端 LocalDateTime，接口按 UTC 语义传输，字符串不带时区偏移。
export type LocalDateTimeString = string
