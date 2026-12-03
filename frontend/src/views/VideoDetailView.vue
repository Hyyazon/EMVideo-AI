<script setup lang="ts">
import { ElButton, ElDialog, ElMessage, ElSkeleton } from 'element-plus'
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { getAnalysisTaskPage, submitAnalysisTask } from '@/api/analysis'
import { ApiError } from '@/api/http'
import { getMedia, getMediaPlayUrl } from '@/api/media'
import MediaDeleteDialog from '@/components/MediaDeleteDialog.vue'
import MediaStatusTag from '@/components/MediaStatusTag.vue'
import { AnalysisTaskStatus } from '@/types/analysis'
import type { AnalysisTaskListVO } from '@/types/analysis'
import { MediaStatus } from '@/types/media'
import type { MediaVO } from '@/types/media'
import { analysisStatusDisplay } from '@/utils/analysis-task-display'
import { formatFileSize } from '@/utils/format-file-size'
import { formatDuration, formatUploadTime } from '@/utils/format-media'
import { canDeleteMedia } from '@/utils/media-deletion'
import type { MediaDeletionResult } from '@/utils/media-deletion'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-dialog.css'
import 'element-plus/theme-chalk/el-message.css'
import 'element-plus/theme-chalk/el-overlay.css'
import 'element-plus/theme-chalk/el-skeleton.css'
import 'element-plus/theme-chalk/el-skeleton-item.css'

const props = defineProps<{ id: string }>()
const router = useRouter()

interface DetailProblem {
  message: string
  retryable: boolean
  status?: MediaStatus.DELETING
}

interface PlaybackSource {
  url: string
  expiresAt: number
  requestId: number
}

type AnalysisSubmission = 'submitting' | 'checking' | 'unconfirmed' | 'history-checked'

const unavailableMessage = '视频不存在或当前账号无权访问。'
const expiredMessage = '播放地址已过期，请重新获取后播放。'
const media = shallowRef<MediaVO | null>(null)
const detailLoading = ref<boolean>(true)
const detailProblem = shallowRef<DetailProblem | null>(null)
const deleteTarget = shallowRef<MediaVO | null>(null)
const deletionNotice = ref<string>('')
const analysisSubmission = ref<AnalysisSubmission | null>(null)
const analysisBusy = computed<boolean>(() => analysisSubmission.value === 'submitting' || analysisSubmission.value === 'checking')
const analysisError = ref<string>('')
const latestAnalysisTask = shallowRef<AnalysisTaskListVO | null>(null)
const newAnalysisConfirmOpen = ref<boolean>(false)
const canRecheckAnalysis = computed<boolean>(() =>
  analysisSubmission.value === 'unconfirmed' || analysisSubmission.value === 'history-checked')

const player = shallowRef<HTMLVideoElement | null>(null)
const source = shallowRef<PlaybackSource | null>(null)
const signing = ref<boolean>(false)
const buffering = ref<boolean>(false)
const expired = ref<boolean>(false)
const playbackError = ref<string>('')
let detailRequest: number = 0
let sourceRequest: number = 0
let expiryTimer: number | null = null

function describeDetailError(error: ApiError): DetailProblem {
  if (error.code === 1006 || error.status === 404) {
    return { message: unavailableMessage, retryable: false }
  }
  if (error.code === 2001) {
    return { message: '视频正在删除，详情暂时不可用。', retryable: true, status: MediaStatus.DELETING }
  }
  return {
    message: error.message,
    retryable: error.status === null || error.status >= 500,
  }
}

function describeSigningError(error: ApiError): string {
  if (error.code === 1006 || error.status === 404) {
    return unavailableMessage
  }
  if (error.code === 2001) {
    return '视频状态已变化，暂时无法播放。'
  }
  if (error.code === 5001) {
    return '对象存储暂时无法签发播放地址，请稍后重试。'
  }
  return `获取播放地址失败。${error.message}`
}

function describePlayerError(error: MediaError | null, online: boolean): string {
  if (!online) {
    return '网络已断开，请恢复连接后重新获取播放地址。'
  }
  switch (error?.code) {
    case MediaError.MEDIA_ERR_NETWORK:
      return '视频传输中断，请检查网络和对象存储连接。'
    case MediaError.MEDIA_ERR_DECODE:
      return '浏览器无法解码视频，视频编码可能不受支持或文件已损坏。'
    case MediaError.MEDIA_ERR_SRC_NOT_SUPPORTED:
      return '无法载入视频。请检查对象存储地址能否访问，以及浏览器是否支持此视频格式。'
    default:
      return '视频播放已中断，请重新获取播放地址。'
  }
}

function releasePlayback(): void {
  sourceRequest += 1
  if (expiryTimer !== null) {
    window.clearTimeout(expiryTimer)
    expiryTimer = null
  }
  source.value = null
  signing.value = false
  buffering.value = false
  expired.value = false
  playbackError.value = ''
  const video = player.value
  if (video?.hasAttribute('src')) {
    video.pause()
    video.removeAttribute('src')
    video.load()
  }
}

async function loadPlayback(): Promise<void> {
  const current = media.value
  if (current?.status !== MediaStatus.AVAILABLE || signing.value) {
    return
  }
  releasePlayback()
  const requestId = sourceRequest
  const startedAt = Date.now()
  signing.value = true
  try {
    const result = await getMediaPlayUrl(current.id)
    if (requestId !== sourceRequest) {
      return
    }
    const expiresAt = startedAt + result.expirySeconds * 1000
    buffering.value = true
    source.value = { url: result.url, expiresAt, requestId }
    // 已缓冲的视频可以继续播放，签名过期只提示重新获取。
    expiryTimer = window.setTimeout(() => {
      expired.value = true
      expiryTimer = null
    }, Math.max(0, expiresAt - Date.now()))
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (requestId === sourceRequest) {
      playbackError.value = describeSigningError(error)
    }
  } finally {
    if (requestId === sourceRequest) {
      signing.value = false
    }
  }
}

async function loadDetail(rawId: string): Promise<void> {
  const requestId = ++detailRequest
  releasePlayback()
  deleteTarget.value = null
  deletionNotice.value = ''
  analysisSubmission.value = null
  analysisError.value = ''
  latestAnalysisTask.value = null
  newAnalysisConfirmOpen.value = false
  media.value = null
  detailProblem.value = null
  const mediaId = Number(rawId)
  if (!/^\d+$/.test(rawId) || !Number.isSafeInteger(mediaId) || mediaId < 1) {
    detailLoading.value = false
    detailProblem.value = { message: '视频编号无效。', retryable: false }
    return
  }
  detailLoading.value = true
  try {
    const result = await getMedia(mediaId)
    if (requestId !== detailRequest) {
      return
    }
    media.value = result
    if (result.status === MediaStatus.AVAILABLE) {
      void loadPlayback()
    }
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (requestId === detailRequest) {
      detailProblem.value = describeDetailError(error)
    }
  } finally {
    if (requestId === detailRequest) {
      detailLoading.value = false
    }
  }
}

function isUncertainSubmission(error: ApiError): boolean {
  const status = error.status
  return status === null || status === 408 || status >= 500
    || (status >= 200 && status < 300 && error.code === null)
}

async function checkAnalysisSubmission(): Promise<void> {
  const current = media.value
  if (!current || analysisSubmission.value === 'checking' || deleteTarget.value) {
    return
  }
  const requestId = detailRequest
  analysisSubmission.value = 'checking'
  analysisError.value = ''
  latestAnalysisTask.value = null
  try {
    // 先查排队任务，再查运行中任务，以覆盖核对期间从排队进入运行的情况。
    for (const status of [AnalysisTaskStatus.QUEUED, AnalysisTaskStatus.RUNNING]) {
      const result = await getAnalysisTaskPage({ mediaId: current.id, page: 1, pageSize: 1, status })
      if (requestId !== detailRequest) {
        return
      }
      const activeTask = result.records[0]
      if (activeTask) {
        await router.push({ name: 'analysis-task-detail', params: { taskId: activeTask.id } })
        return
      }
    }
    const history = await getAnalysisTaskPage({ mediaId: current.id, page: 1, pageSize: 1 })
    if (requestId !== detailRequest) {
      return
    }
    latestAnalysisTask.value = history.records[0] ?? null
    analysisSubmission.value = 'history-checked'
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (requestId === detailRequest) {
      analysisError.value = `提交结果未确认，查询分析任务失败。${error.message}请重新核对提交结果。`
    }
  } finally {
    if (requestId === detailRequest && analysisSubmission.value === 'checking') {
      analysisSubmission.value = 'unconfirmed'
    }
  }
}

function recheckAnalysisSubmission(): void {
  if (canRecheckAnalysis.value && !newAnalysisConfirmOpen.value) {
    void checkAnalysisSubmission()
  }
}

function requestAnalysis(): void {
  if (analysisSubmission.value === 'history-checked') {
    newAnalysisConfirmOpen.value = true
    return
  }
  void startAnalysis()
}

async function startAnalysis(): Promise<void> {
  const current = media.value
  const previousSubmission = analysisSubmission.value
  if (current?.status !== MediaStatus.AVAILABLE || analysisBusy.value
    || previousSubmission === 'unconfirmed' || deleteTarget.value
    || (previousSubmission === 'history-checked' && !newAnalysisConfirmOpen.value)) {
    return
  }
  const requestId = detailRequest
  analysisSubmission.value = 'submitting'
  newAnalysisConfirmOpen.value = false
  analysisError.value = ''
  try {
    const taskId = await submitAnalysisTask(current.id)
    if (requestId !== detailRequest) {
      return
    }
    if (!Number.isSafeInteger(taskId) || taskId < 1) {
      throw new ApiError('服务器返回了无效的任务编号，无法确认提交结果。', 200, null)
    }
    await router.push({ name: 'analysis-task-detail', params: { taskId } })
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (requestId === detailRequest) {
      if (error.code === 1006 || error.status === 404) {
        analysisError.value = unavailableMessage
      } else if (error.code === 2001) {
        analysisError.value = '当前视频不可用，请刷新详情后再试。'
      } else if (isUncertainSubmission(error)) {
        await checkAnalysisSubmission()
      } else {
        analysisError.value = error.message
      }
    }
  } finally {
    if (requestId === detailRequest && analysisSubmission.value === 'submitting') {
      analysisSubmission.value = previousSubmission
    }
  }
}

async function applyDeletionResult(id: number, result: MediaDeletionResult): Promise<void> {
  if (media.value?.id !== id) {
    return
  }
  if (result.kind === 'present') {
    media.value = result.media
    deletionNotice.value = result.message
    if (result.media.status !== MediaStatus.AVAILABLE) {
      releasePlayback()
    }
    return
  }

  releasePlayback()
  media.value = null
  deletionNotice.value = ''
  if (result.kind === 'deleted' || result.kind === 'missing') {
    ElMessage({ type: result.kind === 'deleted' ? 'success' : 'info', message: result.message })
    await router.replace({ name: 'videos' })
    return
  }
  detailProblem.value = {
    message: result.message,
    retryable: true,
    ...(result.kind === 'deleting' ? { status: MediaStatus.DELETING } : {}),
  }
}

function handlePlayerReady(event: Event): void {
  if (source.value && event.currentTarget === player.value) {
    buffering.value = false
  }
}

function handlePlayerWaiting(event: Event): void {
  if (source.value && event.currentTarget === player.value) {
    if (!navigator.onLine) {
      handlePlayerError(event)
      return
    }
    buffering.value = true
  }
}

function handlePlayerError(event: Event): void {
  const video = player.value
  const current = source.value
  if (!current || !video || event.currentTarget !== video) {
    return
  }
  const message = Date.now() >= current.expiresAt
    ? expiredMessage
    : describePlayerError(video.error, navigator.onLine)
  releasePlayback()
  playbackError.value = message
}

watch(() => props.id, loadDetail, { immediate: true })
onBeforeUnmount(() => {
  detailRequest += 1
  releasePlayback()
})
</script>

<template>
  <section aria-labelledby="video-detail-title">
    <header class="detail-header">
      <div>
        <RouterLink :to="{ name: 'videos' }">返回视频库</RouterLink>
        <h1 id="video-detail-title">{{ media?.mediaName ?? '视频详情' }}</h1>
      </div>
      <div v-if="media" class="detail-actions">
        <ElButton v-if="media.status === MediaStatus.AVAILABLE" type="primary"
          :loading="analysisBusy" :disabled="analysisBusy || analysisSubmission === 'unconfirmed' || !!deleteTarget"
          @click="requestAnalysis">
          {{ analysisSubmission === 'history-checked' ? '发起新的分析' : '开始分析' }}
        </ElButton>
        <ElButton v-if="canRecheckAnalysis" :disabled="!!deleteTarget"
          @click="recheckAnalysisSubmission">重新核对提交结果</ElButton>
        <ElButton type="danger" plain :disabled="!canDeleteMedia(media.status) || !!deleteTarget || analysisBusy"
          @click="deleteTarget = media">删除视频</ElButton>
      </div>
    </header>
    <MediaDeleteDialog :key="id" v-model:media="deleteTarget" @resolved="applyDeletionResult" />
    <p v-if="deletionNotice" class="notice detail-deletion-notice" role="status">{{ deletionNotice }}</p>
    <p v-if="analysisSubmission === 'checking'" class="notice detail-analysis-error" role="status">
      提交结果暂未确认，正在查询该视频的分析任务…
    </p>
    <p v-if="analysisError" class="notice notice--error detail-analysis-error" role="alert">{{ analysisError }}</p>
    <div v-if="analysisSubmission === 'history-checked'" class="notice detail-analysis-review">
      <p role="status">
        {{ latestAnalysisTask ? '提交结果仍未确认。请打开最近一条分析任务核对。'
          : '暂未查到该视频的分析历史，提交结果仍未确认。' }}
      </p>
      <div v-if="latestAnalysisTask" class="analysis-task-summary">
        <RouterLink :to="{ name: 'analysis-task-detail', params: { taskId: latestAnalysisTask.id } }">
          任务 #{{ latestAnalysisTask.id }}
        </RouterLink>
        <span>{{ analysisStatusDisplay[latestAnalysisTask.status].label }}</span>
        <span>创建时间 <time :datetime="latestAnalysisTask.createTime">{{ formatUploadTime(latestAnalysisTask.createTime) }}</time></span>
      </div>
    </div>

    <div v-if="detailLoading" class="detail-card" role="status">
      <p class="loading-message">正在加载视频详情…</p>
      <ElSkeleton :rows="3" animated aria-hidden="true" />
    </div>
    <div v-else-if="detailProblem" class="detail-card">
      <MediaStatusTag v-if="detailProblem.status !== undefined" class="detail-problem-status"
        :status="detailProblem.status" />
      <p class="notice notice--error" role="alert">{{ detailProblem.message }}</p>
      <ElButton v-if="detailProblem.retryable" class="detail-retry" @click="loadDetail(id)">重新加载详情</ElButton>
    </div>
    <div v-else-if="media" class="detail-grid">
      <section class="detail-card" aria-labelledby="video-player-title">
        <header class="player-header">
          <h2 id="video-player-title">视频播放</h2>
          <ElButton v-if="media.status === MediaStatus.AVAILABLE" size="small" :disabled="signing" @click="loadPlayback">
            重新获取播放地址
          </ElButton>
        </header>

        <div class="player-stage">
          <video v-if="source" :key="source.requestId" ref="player" :src="source.url" controls playsinline
            preload="metadata" :aria-label="media.mediaName" @loadedmetadata="handlePlayerReady"
            @canplay="handlePlayerReady" @playing="handlePlayerReady" @pause="handlePlayerReady"
            @waiting="handlePlayerWaiting" @error="handlePlayerError">
            当前浏览器不支持 HTML5 视频播放。
          </video>
          <p v-if="signing || buffering" class="player-message" role="status">
            {{ signing ? '正在获取播放地址…' : '正在载入视频…' }}
          </p>
          <p v-else-if="playbackError" class="player-message" role="alert">{{ playbackError }}</p>
          <p v-else-if="media.status !== MediaStatus.AVAILABLE" class="player-message">
            当前状态暂不可播放。
          </p>
        </div>
        <p v-if="expired" class="notice expiry-notice" role="status">
          播放地址已过期。如继续播放或拖动进度失败，请重新获取。
        </p>
      </section>

      <section class="detail-card" aria-labelledby="video-meta-title">
        <h2 id="video-meta-title">文件信息</h2>
        <dl class="media-facts">
          <div><dt>文件大小</dt><dd>{{ formatFileSize(media.fileSize) }}</dd></div>
          <div><dt>时长</dt><dd>{{ formatDuration(media.durationMs) }}</dd></div>
          <div><dt>状态</dt><dd><MediaStatusTag :status="media.status" /></dd></div>
          <div>
            <dt>上传时间</dt>
            <dd><time :datetime="media.createTime">{{ formatUploadTime(media.createTime) }}</time></dd>
          </div>
        </dl>
      </section>
    </div>
    <ElDialog v-model="newAnalysisConfirmOpen" title="确认发起新的分析" width="min(31rem, calc(100% - 2rem))"
      append-to-body :close-on-click-modal="false">
      <p>上一次提交的结果仍未确认。继续将发起一次新的提交，可能为该视频创建另一条分析任务。</p>
      <template #footer>
        <ElButton @click="newAnalysisConfirmOpen = false">取消</ElButton>
        <ElButton type="primary" @click="startAnalysis">确认新提交</ElButton>
      </template>
    </ElDialog>
  </section>
</template>

<style scoped>
.detail-header {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  justify-content: space-between;
  gap: 0.8rem;
  margin-bottom: 1.5rem;
}

.detail-header > div {
  min-width: 0;
}

.detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.6rem;
}

.detail-actions .el-button {
  margin-inline-start: 0;
}

.detail-analysis-error,
.detail-analysis-review,
.detail-deletion-notice,
.detail-problem-status {
  margin-bottom: 0.8rem;
}

.detail-analysis-review p {
  margin: 0;
}

.analysis-task-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 0.35rem 0.9rem;
  margin-top: 0.35rem;
}

.detail-header h1 {
  margin: 0.65rem 0 0;
  font-size: clamp(1.65rem, 3vw, 2.1rem);
  line-height: 1.25;
  overflow-wrap: anywhere;
}

.detail-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(12rem, 16rem);
  align-items: start;
  gap: 1rem;
}

.detail-card {
  min-width: 0;
  padding: clamp(0.8rem, 2vw, 1.2rem);
  border: 1px solid var(--border);
  border-radius: var(--panel-radius);
  background: var(--surface);
  box-shadow: var(--panel-shadow);
}

.detail-card h2 {
  margin: 0;
  font-size: 1.05rem;
}

.loading-message {
  margin: 0 0 1rem;
  color: var(--muted);
}

.detail-retry,
.expiry-notice {
  margin-top: 0.8rem;
}

.player-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.55rem;
  margin-bottom: 0.75rem;
}

.player-stage {
  position: relative;
  display: grid;
  min-height: 9rem;
  aspect-ratio: 16 / 9;
  place-items: center;
  overflow: hidden;
  border-radius: 0.55rem;
  background: #101622;
}

.player-stage video {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.player-message {
  position: relative;
  max-width: 25rem;
  margin: 0.65rem;
  padding: 0.45rem 0.7rem;
  border-radius: 0.5rem;
  background: #101622;
  color: #f2f5fc;
  text-align: center;
  pointer-events: none;
}

.media-facts {
  display: grid;
  gap: 0.9rem;
  margin: 1rem 0 0;
}

.media-facts dt {
  color: var(--muted);
  font-size: 0.86rem;
}

.media-facts dd {
  margin: 0.2rem 0 0;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 65rem) {
  .detail-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .media-facts {
    grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr));
  }
}
</style>
