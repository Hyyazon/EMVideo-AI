import type { AnalysisTaskListVO, AnalysisTaskPageQueryDTO, AnalysisTaskVO } from '@/types/analysis'
import type { PageResult } from '@/types/common'
import { authenticatedClient, requestData, requestVoid } from './http'

export function submitAnalysisTask(mediaId: number): Promise<number> {
  return requestData<number>(authenticatedClient, { method: 'POST', url: '/analysis/tasks', params: { mediaId } })
}

export function getAnalysisTask(taskId: number): Promise<AnalysisTaskVO> {
  return requestData<AnalysisTaskVO>(authenticatedClient, { method: 'GET', url: `/analysis/tasks/${taskId}` })
}

export function getAnalysisTaskPage(params: AnalysisTaskPageQueryDTO): Promise<PageResult<AnalysisTaskListVO>> {
  return requestData<PageResult<AnalysisTaskListVO>>(authenticatedClient, { method: 'GET', url: '/analysis/tasks', params })
}

export function retryAnalysisTask(taskId: number): Promise<void> {
  return requestVoid(authenticatedClient, { method: 'POST', url: `/analysis/tasks/${taskId}/retry` })
}
