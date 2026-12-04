import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('../src/utils/format-media.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { formatUploadTime, formatDuration } = await import(
  'data:text/javascript;base64,' + Buffer.from(outputText).toString('base64')
)

test('将 UTC 接口时间和显式偏移时间转换为北京时间', () => {
  const cases = [
    ['2026-12-03T02:00:00', '2026-12-03 10:00'],
    ['2026-12-03T11:05:38', '2026-12-03 19:05'],
    ['2026-12-03T16:30:00', '2026-12-04 00:30'],
    ['2026-12-03T11:05:38Z', '2026-12-03 19:05'],
    ['2026-12-03T11:05:38+08', '2026-12-03 11:05'],
    ['2026-12-03T11:05:38+0800', '2026-12-03 11:05'],
    ['2026-12-03T11:05:38+08:00', '2026-12-03 11:05'],
    ['2026-12-03T11:05:38-05:00', '2026-12-04 00:05'],
    ['2026-12-03T11:05:38.123456789Z', '2026-12-03 19:05'],
    ['2026-12-03 11:05', '2026-12-03 19:05'],
    ['2028-02-29T16:00:00', '2028-03-01 00:00'],
  ]

  for (const [input, expected] of cases) {
    assert.equal(formatUploadTime(input), expected, input)
  }
})

test('无效日期、时间、偏移量和空值显示占位符', () => {
  const invalidInputs = [
    '',
    null,
    'invalid',
    '2026-02-29T11:05:38+08:00',
    '2026-12-03T24:00:00',
    '2026-12-03T11:60:00',
    '2026-12-03T11:05:60',
    '2026-12-03T11:05:38+08:60',
    '2026-12-03T11:05:38+25:00',
  ]

  for (const input of invalidInputs) {
    assert.equal(formatUploadTime(input), '—', String(input))
  }
})

test('视频时长继续按分钟和秒钟展示', () => {
  assert.equal(formatDuration(null), '—')
  assert.equal(formatDuration(0), '00:00')
  assert.equal(formatDuration(121999), '02:01')
})
