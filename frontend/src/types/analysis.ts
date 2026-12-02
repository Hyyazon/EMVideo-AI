import type { LocalDateTimeString } from './common'

export enum AnalysisTaskStatus {
  QUEUED = 0,
  RUNNING = 1,
  SUCCESS = 2,
  FAILED = 3,
}

export enum AnalysisTaskStage {
  PENDING = 0,
  AUDIO_EXTRACTION = 1,
  TRANSCRIBING = 2,
  SUMMARIZING = 3,
  COMPLETED = 4,
}

export interface AnalysisTaskPageQueryDTO {
  page?: number
  pageSize?: number
  mediaId?: number
  status?: AnalysisTaskStatus
}

export interface VideoSummary {
  summary: string
  keywords: string[]
  keyPoints: string[]
}

export interface AnalysisTaskListVO {
  id: number
  mediaId: number
  status: AnalysisTaskStatus
  stage: AnalysisTaskStage
  retryCount: number
  recoveryCount: number
  retryable: boolean
  errorCode: number | null
  errorMessage: string | null
  startTime: LocalDateTimeString | null
  finishTime: LocalDateTimeString | null
  createTime: LocalDateTimeString
  updateTime: LocalDateTimeString
}

export interface AnalysisTaskVO extends AnalysisTaskListVO {
  transcript: string | null
  result: VideoSummary | null
  asrModel: string
  llmModel: string
}
