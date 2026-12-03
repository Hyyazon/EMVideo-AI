import type { TagProps } from 'element-plus'
import { AnalysisTaskStage, AnalysisTaskStatus } from '@/types/analysis'

export const analysisStatusDisplay = {
  [AnalysisTaskStatus.QUEUED]: { label: '等待执行', type: 'info' },
  [AnalysisTaskStatus.RUNNING]: { label: '正在执行', type: 'primary' },
  [AnalysisTaskStatus.SUCCESS]: { label: '分析成功', type: 'success' },
  [AnalysisTaskStatus.FAILED]: { label: '分析失败', type: 'danger' },
} satisfies Record<AnalysisTaskStatus, { label: string; type: TagProps['type'] }>

export const analysisStageLabels = {
  [AnalysisTaskStage.PENDING]: '等待处理',
  [AnalysisTaskStage.AUDIO_EXTRACTION]: '音频提取',
  [AnalysisTaskStage.TRANSCRIBING]: '语音转录',
  [AnalysisTaskStage.SUMMARIZING]: '内容分析',
  [AnalysisTaskStage.COMPLETED]: '分析完成',
} satisfies Record<AnalysisTaskStage, string>
