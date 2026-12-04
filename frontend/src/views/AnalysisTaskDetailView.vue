<script setup lang="ts">
import { ElButton, ElDialog, ElSkeleton, ElTag } from 'element-plus'
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { getAnalysisTask, retryAnalysisTask } from '@/api/analysis'
import { ApiError } from '@/api/http'
import { AnalysisTaskStatus } from '@/types/analysis'
import type { AnalysisTaskVO } from '@/types/analysis'
import { analysisStageLabels as stages, analysisStatusDisplay as statuses } from '@/utils/analysis-task-display'
import { formatUploadTime as formatTaskTime } from '@/utils/format-media'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-dialog.css'
import 'element-plus/theme-chalk/el-overlay.css'
import 'element-plus/theme-chalk/el-skeleton.css'
import 'element-plus/theme-chalk/el-skeleton-item.css'
import 'element-plus/theme-chalk/el-tag.css'

const props = defineProps<{ taskId: string }>()

interface DetailProblem {
  message: string
  canReload: boolean
}

type RetryCheck =
  | { kind: 'accepted' }
  | { kind: 'rejected' }
  | { kind: 'uncertain'; previousRetryCount: number }

interface RetryNotice {
  message: string
  isError: boolean
}

const retryCheckHint: Record<RetryCheck['kind'], string> = {
  accepted: '重试已受理，任务状态尚未更新。',
  rejected: '重试未受理，任务状态尚未核对。',
  uncertain: '重试结果尚未确认。',
}

const pollDelay = 2_000
const automaticRetryDelays = [5_000, 10_000, 20_000, 30_000, 30_000]
const task = shallowRef<AnalysisTaskVO | null>(null)
const problem = shallowRef<DetailProblem | null>(null)
const loading = ref<boolean>(true)
const summaryExpanded = ref<boolean>(false)
const transcriptExpanded = ref<boolean>(false)
const retryDialogOpen = ref<boolean>(false)
const retryRequest = shallowRef<AbortController | null>(null)
const retryCheck = shallowRef<RetryCheck | null>(null)
const retryNotice = shallowRef<RetryNotice | null>(null)
const canSubmitRetry = computed<boolean>(() => task.value?.retryable === true
  && !loading.value && !problem.value && !retryRequest.value && !retryCheck.value)
const summary = computed<string>(() => task.value?.result?.summary ?? '')
const transcript = computed<string>(() => task.value?.transcript ?? '')
const summaryPreview = computed<string>(() => previewText(summary.value))
const transcriptPreview = computed<string>(() => previewText(transcript.value))
let activeRequest: AbortController | null = null
let pollTimer: number | null = null
let consecutiveLoadFailures: number = 0

function previewText(text: string): string {
  const firstLines = text.split('\n', 9).slice(0, 8).join('\n')
  const preview = Array.from(firstLines).slice(0, 600).join('')
  return preview.length < text.length ? `${preview.trimEnd()}…` : text
}

function isActive(status: AnalysisTaskStatus): boolean {
  return status === AnalysisTaskStatus.QUEUED || status === AnalysisTaskStatus.RUNNING
}

function describeLoadError(error: ApiError): DetailProblem {
  if (error.code === 1006 || error.status === 404) {
    return { message: '分析任务不存在或当前账号无权访问。', canReload: false }
  }
  return {
    message: error.message,
    canReload: error.status === null || error.status === 408 || error.status === 429 || error.status >= 500,
  }
}

function canAutomaticallyRetryLoad(error: ApiError): boolean {
  const status = error.status
  return status === null
    ? error.code === null
    : [408, 429, 500, 502, 503, 504].includes(status)
}

function isUncertainRetryError(error: ApiError): boolean {
  const status = error.status
  return status === null || status === 408 || status >= 500
    || (status >= 200 && status < 300 && error.code === null)
}

function applyRetryCheck(latest: AnalysisTaskVO): void {
  const check = retryCheck.value
  if (!check) {
    return
  }
  retryCheck.value = null
  if (check.kind === 'accepted') {
    retryNotice.value = { message: '重试已受理，任务状态已更新。', isError: false }
  } else if (check.kind === 'uncertain') {
    const retried = latest.retryCount > check.previousRetryCount || isActive(latest.status)
    const message = retried
      ? '已核对服务器状态，任务已重新进入执行流程。'
      : latest.status === AnalysisTaskStatus.FAILED && latest.retryable
        ? '服务器返回的最新状态仍为失败。你可以确认后再次手动重试。'
        : '已核对服务器最新任务状态。'
    retryNotice.value = { message, isError: false }
  }
}

function clearPollTimer(): void {
  if (pollTimer !== null) {
    window.clearTimeout(pollTimer)
    pollTimer = null
  }
}

function stopPolling(): void {
  clearPollTimer()
  activeRequest?.abort()
  activeRequest = null
}

function stopTaskRequests(): void {
  stopPolling()
  retryRequest.value?.abort()
  retryRequest.value = null
}

async function loadTask(id: number): Promise<void> {
  if (activeRequest) {
    return
  }
  clearPollTimer()
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  let nextDelay: number | null = null

  try {
    const result = await getAnalysisTask(id, request.signal)
    if (!request.signal.aborted) {
      task.value = result
      problem.value = null
      consecutiveLoadFailures = 0
      applyRetryCheck(result)
      if (isActive(result.status)) {
        nextDelay = pollDelay
      }
    }
  } catch (error) {
    if (request.signal.aborted) {
      return
    }
    if (!(error instanceof ApiError)) {
      throw error
    }
    const detail = describeLoadError(error)
    problem.value = detail
    if (!detail.canReload) {
      task.value = null
    } else if (!retryCheck.value && (!task.value || isActive(task.value.status)) && canAutomaticallyRetryLoad(error)) {
      nextDelay = automaticRetryDelays[consecutiveLoadFailures] ?? null
      consecutiveLoadFailures += 1
      if (nextDelay === null) {
        problem.value = { ...detail, message: `${detail.message}已停止自动刷新，请手动刷新。` }
      }
    }
  } finally {
    if (!request.signal.aborted) {
      activeRequest = null
      loading.value = false
      if (nextDelay !== null) {
        pollTimer = window.setTimeout(() => {
          pollTimer = null
          void loadTask(id)
        }, nextDelay)
      }
    }
  }
}

function openTask(rawId: string): void {
  stopTaskRequests()
  consecutiveLoadFailures = 0
  task.value = null
  problem.value = null
  summaryExpanded.value = false
  transcriptExpanded.value = false
  retryDialogOpen.value = false
  retryCheck.value = null
  retryNotice.value = null
  const id = Number(rawId)
  if (!/^\d+$/.test(rawId) || !Number.isSafeInteger(id) || id < 1) {
    loading.value = false
    problem.value = { message: '分析任务编号无效。', canReload: false }
    return
  }
  void loadTask(id)
}

function refreshTask(): void {
  if (problem.value && (problem.value.canReload || retryCheck.value) && !retryRequest.value) {
    void loadTask(Number(props.taskId))
  }
}

async function confirmRetry(): Promise<void> {
  const current = task.value
  if (!current || !canSubmitRetry.value || !retryDialogOpen.value) {
    return
  }
  retryDialogOpen.value = false
  const request = new AbortController()
  retryRequest.value = request
  retryNotice.value = null
  try {
    await retryAnalysisTask(current.id, request.signal)
    if (!request.signal.aborted) {
      retryCheck.value = { kind: 'accepted' }
    }
  } catch (error) {
    if (request.signal.aborted) {
      return
    }
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (isUncertainRetryError(error)) {
      retryCheck.value = { kind: 'uncertain', previousRetryCount: current.retryCount }
    } else {
      const code = error.code === null ? '' : `（${error.code}）`
      retryNotice.value = { message: `${error.message}${code}`, isError: true }
      if (error.status === 409 || error.status === 404) {
        retryCheck.value = { kind: 'rejected' }
      } else if (error.status === 401 || error.status === 403) {
        task.value = null
      }
    }
  } finally {
    if (!request.signal.aborted) {
      retryRequest.value = null
    }
  }
  if (!request.signal.aborted && retryCheck.value) {
    await loadTask(current.id)
  }
}

watch(() => props.taskId, openTask, { immediate: true })
onBeforeUnmount(stopTaskRequests)
</script>

<template>
  <section aria-labelledby="analysis-detail-title">
    <header class="task-header">
      <RouterLink v-if="task" :to="{ name: 'video-detail', params: { id: task.mediaId } }">返回视频详情</RouterLink>
      <RouterLink v-else :to="{ name: 'videos' }">返回视频库</RouterLink>
      <h1 id="analysis-detail-title">分析任务详情</h1>
    </header>

    <p v-if="retryNotice" class="notice retry-feedback" :class="{ 'notice--error': retryNotice.isError }"
      :role="retryNotice.isError ? 'alert' : 'status'">{{ retryNotice.message }}</p>
    <p v-if="retryRequest || (retryCheck && loading)" class="notice retry-feedback" role="status">
      {{ retryRequest ? '正在提交重试…' : '正在核对任务状态…' }}
    </p>
    <div v-if="loading && !task && !problem" class="task-panel task-loading" role="status">
      <p>正在加载任务详情…</p>
      <ElSkeleton :rows="3" animated aria-hidden="true" />
    </div>
    <div v-if="problem" class="task-notice">
      <p class="notice notice--error" role="alert">
        {{ retryCheck ? retryCheckHint[retryCheck.kind] : task ? '暂时无法更新，当前显示上次获取的任务状态。' : '' }}
        {{ problem.message }}
      </p>
      <ElButton v-if="problem.canReload || retryCheck" :loading="loading" :disabled="loading" @click="refreshTask">
        {{ retryCheck ? '核对重试结果' : '刷新任务' }}
      </ElButton>
    </div>
    <div v-if="task" class="task-panel">
      <header class="task-panel-header">
        <h2>任务 #{{ task.id }}</h2>
        <ElTag :type="statuses[task.status].type" effect="light" round disable-transitions aria-live="polite">
          {{ statuses[task.status].label }}
        </ElTag>
      </header>
      <dl class="task-facts">
        <div><dt>视频编号</dt><dd>{{ task.mediaId }}</dd></div>
        <div>
          <dt>{{ task.status === AnalysisTaskStatus.FAILED ? '最后执行阶段' : '当前阶段' }}</dt>
          <dd>{{ stages[task.stage] }}</dd>
        </div>
        <div><dt>提交时间</dt><dd><time :datetime="task.createTime">{{ formatTaskTime(task.createTime) }}</time></dd></div>
        <div>
          <dt>开始时间</dt>
          <dd><time v-if="task.startTime" :datetime="task.startTime">{{ formatTaskTime(task.startTime) }}</time><span v-else>—</span></dd>
        </div>
        <div>
          <dt>完成时间</dt>
          <dd><time v-if="task.finishTime" :datetime="task.finishTime">{{ formatTaskTime(task.finishTime) }}</time><span v-else>—</span></dd>
        </div>
        <div><dt>手动重试次数</dt><dd>{{ task.retryCount }}</dd></div>
        <div><dt>自动恢复次数</dt><dd>{{ task.recoveryCount }}</dd></div>
      </dl>
    </div>

    <section v-if="task?.status === AnalysisTaskStatus.SUCCESS || task?.status === AnalysisTaskStatus.FAILED"
      class="task-panel task-outcome" aria-labelledby="task-outcome-title">
      <header class="task-panel-header task-outcome-header">
        <h2 id="task-outcome-title">{{ task.status === AnalysisTaskStatus.SUCCESS ? '分析结果' : '失败详情' }}</h2>
        <ElButton v-if="task.retryable === true" type="primary" :loading="!!retryRequest"
          :disabled="!canSubmitRetry || retryDialogOpen" @click="retryDialogOpen = true">
          重试任务
        </ElButton>
      </header>
      <template v-if="task.status === AnalysisTaskStatus.SUCCESS">
        <template v-if="task.result">
          <section class="result-block" aria-labelledby="task-summary-title">
            <h3 id="task-summary-title">分析摘要</h3>
            <p id="task-summary" class="result-text">{{ summaryExpanded ? summary : summaryPreview }}</p>
            <ElButton v-if="summaryPreview !== summary" link type="primary" :aria-expanded="summaryExpanded"
              aria-controls="task-summary" @click="summaryExpanded = !summaryExpanded">
              {{ summaryExpanded ? '收起摘要' : '展开摘要' }}
            </ElButton>
          </section>
          <section class="result-block" aria-labelledby="task-keywords-title">
            <h3 id="task-keywords-title">关键词</h3>
            <ul v-if="task.result.keywords.length" class="keyword-list">
              <li v-for="(keyword, index) in task.result.keywords" :key="index">
                <ElTag effect="plain">{{ keyword }}</ElTag>
              </li>
            </ul>
            <p v-else class="result-empty">暂无关键词</p>
          </section>
          <section class="result-block" aria-labelledby="task-key-points-title">
            <h3 id="task-key-points-title">知识点</h3>
            <ul v-if="task.result.keyPoints.length" class="key-point-list">
              <li v-for="(point, index) in task.result.keyPoints" :key="index">{{ point }}</li>
            </ul>
            <p v-else class="result-empty">暂无知识点</p>
          </section>
        </template>
        <p v-else class="result-empty">暂无结构化分析结果</p>
      </template>
      <dl v-else class="failure-facts notice notice--error">
        <div><dt>错误码</dt><dd>{{ task.errorCode ?? '—' }}</dd></div>
        <div><dt>错误信息</dt><dd>{{ task.errorMessage?.trim() || '未提供错误信息' }}</dd></div>
      </dl>
      <section v-if="transcript.trim() || task.status === AnalysisTaskStatus.SUCCESS"
        class="result-block" aria-labelledby="task-transcript-title">
        <h3 id="task-transcript-title">转录文本</h3>
        <p v-if="transcript.trim()" id="task-transcript" class="result-text">
          {{ transcriptExpanded ? transcript : transcriptPreview }}
        </p>
        <p v-else class="result-empty">暂无转录文本</p>
        <ElButton v-if="transcript.trim() && transcriptPreview !== transcript" link type="primary"
          :aria-expanded="transcriptExpanded" aria-controls="task-transcript"
          @click="transcriptExpanded = !transcriptExpanded">
          {{ transcriptExpanded ? '收起转录' : '展开转录' }}
        </ElButton>
      </section>
    </section>

    <ElDialog v-model="retryDialogOpen" title="确认重试分析任务" width="min(31rem, calc(100% - 2rem))" append-to-body
      :close-on-click-modal="false">
      <p class="retry-confirmation">任务 #{{ task?.id }} 将重新排队，本次提交成功后会增加一次手动重试次数。</p>
      <template #footer>
        <ElButton @click="retryDialogOpen = false">取消</ElButton>
        <ElButton type="primary" :disabled="!canSubmitRetry" @click="confirmRetry">确认重试</ElButton>
      </template>
    </ElDialog>
  </section>
</template>

<style scoped>
.task-header {
  margin-bottom: 1.5rem;
}

.task-header h1 {
  margin: 0.65rem 0 0;
  font-size: clamp(1.65rem, 3vw, 2.1rem);
  line-height: 1.25;
}

.task-panel {
  padding: clamp(0.9rem, 3vw, 1.5rem);
  border: 1px solid var(--border);
  border-radius: var(--panel-radius);
  background: var(--surface);
  box-shadow: var(--panel-shadow);
}

.task-panel-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.65rem 0.9rem;
}

.task-panel-header h2 {
  margin: 0;
  font-size: 1.15rem;
}

.task-loading p {
  margin: 0 0 0.8rem;
  color: var(--muted);
}

.task-facts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1rem;
  margin: 1rem 0 0;
}

.task-facts dt {
  color: var(--muted);
  font-size: 0.86rem;
}

.task-facts dd {
  margin: 0.2rem 0 0;
  font-variant-numeric: tabular-nums;
}

.task-notice {
  display: grid;
  justify-items: start;
  gap: 0.65rem;
  margin-bottom: 0.9rem;
}

.retry-feedback {
  margin-bottom: 0.9rem;
}

.retry-confirmation {
  margin: 0;
  overflow-wrap: anywhere;
}

.task-outcome {
  margin-top: 1rem;
}

.task-outcome-header {
  justify-content: space-between;
}

.result-block,
.failure-facts {
  margin-top: 1rem;
}

.result-block h3 {
  margin: 0 0 0.35rem;
  font-size: 1rem;
}

.result-text,
.key-point-list {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.result-text,
.key-point-list,
.result-empty {
  margin: 0;
}

.result-empty {
  color: var(--muted);
}

.keyword-list {
  display: flex;
  flex-wrap: wrap;
  gap: 0.45rem;
  margin: 0;
  padding: 0;
  list-style: none;
}

.keyword-list li {
  min-width: 0;
  max-width: 100%;
}

.keyword-list .el-tag {
  max-width: 100%;
  height: auto;
  min-height: 1.5rem;
  white-space: normal;
  overflow-wrap: anywhere;
}

.key-point-list {
  padding-inline-start: 1.35rem;
}

.key-point-list li + li {
  margin-top: 0.3rem;
}

.failure-facts {
  display: grid;
  gap: 0.55rem;
}

.failure-facts dt {
  font-weight: 600;
}

.failure-facts dd {
  margin: 0;
  overflow-wrap: anywhere;
}

@media (max-width: 62rem) {
  .task-facts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
