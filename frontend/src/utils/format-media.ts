import type { LocalDateTimeString } from '@/types/common'

const dateTimePattern = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?(Z|[+-]\d{2}(?::?\d{2})?)?$/i
const shanghaiTimeFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

export function formatDuration(durationMs: number | null): string {
  if (durationMs === null) {
    return '—'
  }
  const seconds = Math.floor(durationMs / 1000)
  const minutes = String(Math.floor(seconds / 60)).padStart(2, '0')
  return `${minutes}:${String(seconds % 60).padStart(2, '0')}`
}

export function formatUploadTime(value: LocalDateTimeString): string {
  const parsed = typeof value === 'string' ? dateTimePattern.exec(value.trim()) : null
  if (!parsed) {
    return '—'
  }

  const [, date, time, seconds, fraction, offset] = parsed
  const milliseconds = (fraction ?? '').padEnd(3, '0').slice(0, 3)
  const timestamp = `${date}T${time}:${seconds ?? '00'}.${milliseconds}`
  const utc = new Date(`${timestamp}Z`)
  // 检查日历日期，避免 Date 将 2 月 30 日之类的无效日期进位。
  if (Number.isNaN(utc.getTime()) || utc.toISOString().slice(0, 10) !== date) {
    return '—'
  }

  let instant = utc
  if (offset && offset.toUpperCase() !== 'Z') {
    const digits = offset.replace(':', '')
    instant = new Date(`${timestamp}${digits.slice(0, 3)}:${digits.slice(3) || '00'}`)
  }
  if (Number.isNaN(instant.getTime())) {
    return '—'
  }

  const { year, month, day, hour, minute } = Object.fromEntries(
    shanghaiTimeFormatter.formatToParts(instant).map(({ type, value: part }) => [type, part]),
  )
  if (!year || !month || !day || !hour || !minute) {
    return '—'
  }
  return `${year.padStart(4, '0')}-${month}-${day} ${hour}:${minute}`
}
