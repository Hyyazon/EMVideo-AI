<script setup lang="ts">
import { ElButton, ElConfigProvider, ElEmpty, ElInput, ElPagination, ElSkeleton, ElTag } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { getAnalysisTaskPage } from '@/api/analysis'
import { ApiError } from '@/api/http'
import { AnalysisTaskStatus } from '@/types/analysis'
import type { AnalysisTaskListVO, AnalysisTaskPageQueryDTO } from '@/types/analysis'
import type { PageResult } from '@/types/common'
import { analysisStageLabels, analysisStatusDisplay } from '@/utils/analysis-task-display'
import { formatUploadTime as formatTaskTime } from '@/utils/format-media'
import 'element-plus/es/components/pagination/style/css'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-empty.css'
import 'element-plus/theme-chalk/el-input.css'
import 'element-plus/theme-chalk/el-skeleton.css'
import 'element-plus/theme-chalk/el-skeleton-item.css'
import 'element-plus/theme-chalk/el-tag.css'

interface HistoryQuery extends AnalysisTaskPageQueryDTO {
  page: number
  pageSize: number
}

const pageSizes: number[] = [10, 20, 50]
const statusOptions: AnalysisTaskStatus[] = [
  AnalysisTaskStatus.QUEUED,
  AnalysisTaskStatus.RUNNING,
  AnalysisTaskStatus.SUCCESS,
  AnalysisTaskStatus.FAILED,
]
const selectedStatus = ref<AnalysisTaskStatus | null>(null)
const mediaIdInput = ref<string>('')
const validationError = ref<string>('')
const loading = ref<boolean>(true)
const requestError = shallowRef<ApiError | null>(null)
const query = shallowRef<HistoryQuery>({ page: 1, pageSize: 10 })
const result = shallowRef<PageResult<AnalysisTaskListVO> | null>(null)
const hasFilters = computed<boolean>(() => query.value.mediaId !== undefined || query.value.status !== undefined)
let activeRequest: AbortController | null = null

async function loadPage(nextQuery: HistoryQuery): Promise<void> {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  query.value = nextQuery
  loading.value = true
  requestError.value = null
  result.value = null

  try {
    const page = await getAnalysisTaskPage(nextQuery, request.signal)
    if (request.signal.aborted) {
      return
    }
    const lastPage = Math.max(1, Math.ceil(page.total / page.size))
    if (page.current > lastPage) {
      void loadPage({ ...nextQuery, page: lastPage, pageSize: page.size })
      return
    }
    result.value = page
    query.value = { ...nextQuery, page: page.current, pageSize: page.size }
  } catch (error) {
    if (request.signal.aborted) {
      return
    }
    if (!(error instanceof ApiError)) {
      throw error
    }
    requestError.value = error
  } finally {
    if (!request.signal.aborted) {
      activeRequest = null
      loading.value = false
    }
  }
}

function applyFilters(): void {
  const rawMediaId = mediaIdInput.value.trim()
  const mediaId = rawMediaId === '' ? undefined : Number(rawMediaId)
  if (mediaId !== undefined && (!/^\d+$/.test(rawMediaId) || !Number.isSafeInteger(mediaId) || mediaId < 1)) {
    validationError.value = '请输入有效的正整数视频编号。'
    return
  }
  validationError.value = ''
  const status = selectedStatus.value ?? undefined
  const current = query.value
  if (mediaId !== current.mediaId || status !== current.status) {
    void loadPage({ page: 1, pageSize: current.pageSize, mediaId, status })
  }
}

function clearFilters(): void {
  mediaIdInput.value = ''
  selectedStatus.value = null
  applyFilters()
}

function changePage(page: number): void {
  if (page !== query.value.page) {
    void loadPage({ ...query.value, page })
  }
}

function changePageSize(pageSize: number): void {
  if (pageSize !== query.value.pageSize) {
    void loadPage({ ...query.value, page: 1, pageSize })
  }
}

onMounted(() => loadPage(query.value))
onBeforeUnmount(() => activeRequest?.abort())
</script>

<template>
  <section class="analysis-history" aria-labelledby="analysis-history-title">
    <header class="history-header">
      <h1 id="analysis-history-title">分析历史</h1>
    </header>

    <div class="history-panel">
      <form class="history-filters" aria-label="分析任务筛选" @submit.prevent="applyFilters">
        <div class="filter-field">
          <label for="analysis-history-status">任务状态</label>
          <select id="analysis-history-status" v-model="selectedStatus" @change="applyFilters">
            <option :value="null">全部状态</option>
            <option v-for="status in statusOptions" :key="status" :value="status">
              {{ analysisStatusDisplay[status].label }}
            </option>
          </select>
        </div>
        <div class="filter-field">
          <label for="analysis-history-media-id">视频编号</label>
          <ElInput id="analysis-history-media-id" v-model="mediaIdInput" inputmode="numeric" placeholder="输入视频编号"
            :aria-invalid="!!validationError" :aria-describedby="validationError ? 'analysis-history-input-error' : undefined"
            @input="validationError = ''" />
        </div>
        <div class="filter-actions">
          <ElButton type="primary" native-type="submit">筛选</ElButton>
          <ElButton :disabled="!hasFilters && selectedStatus === null && mediaIdInput === ''" @click="clearFilters">
            清除筛选
          </ElButton>
        </div>
        <p v-if="validationError" id="analysis-history-input-error" class="filter-error" role="alert">
          {{ validationError }}
        </p>
      </form>

      <div v-if="loading" class="history-message" role="status">
        <p>正在加载分析任务…</p>
        <ElSkeleton :rows="4" animated aria-hidden="true" />
      </div>
      <div v-else-if="requestError" class="history-message">
        <p class="notice notice--error" role="alert">{{ requestError.message }}</p>
        <ElButton @click="loadPage(query)">重新加载</ElButton>
      </div>
      <ElEmpty v-else-if="!result?.records.length" :description="hasFilters ? '没有符合筛选条件的任务' : '暂无分析任务'" />
      <template v-else>
        <div class="history-table-scroll" role="region" aria-label="分析任务列表" tabindex="0">
          <table class="history-table">
            <thead>
              <tr>
                <th scope="col">任务编号</th>
                <th scope="col">状态</th>
                <th scope="col">视频编号</th>
                <th scope="col">执行阶段</th>
                <th scope="col">创建时间</th>
                <th scope="col">手动重试次数</th>
                <th scope="col">自动恢复次数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="task in result.records" :key="task.id">
                <th scope="row">
                  <RouterLink class="history-task-link" :to="{ name: 'analysis-task-detail', params: { taskId: task.id } }"
                    :aria-label="`查看任务 #${task.id}`">#{{ task.id }}</RouterLink>
                </th>
                <td>
                  <ElTag :type="analysisStatusDisplay[task.status].type" round disable-transitions>
                    {{ analysisStatusDisplay[task.status].label }}
                  </ElTag>
                </td>
                <td>{{ task.mediaId }}</td>
                <td>{{ analysisStageLabels[task.stage] }}</td>
                <td><time :datetime="task.createTime">{{ formatTaskTime(task.createTime) }}</time></td>
                <td>{{ task.retryCount }}</td>
                <td>{{ task.recoveryCount }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <nav class="history-pagination" aria-label="分析历史分页">
          <ElConfigProvider :locale="zhCn">
            <ElPagination :current-page="result.current" :page-size="result.size" :total="result.total"
              :page-sizes="pageSizes" :pager-count="5" layout="total, sizes, prev, pager, next" background
              @update:current-page="changePage" @update:page-size="changePageSize" />
          </ElConfigProvider>
        </nav>
      </template>
    </div>
  </section>
</template>

<style scoped>
.history-header {
  margin-bottom: 1.5rem;
}

.history-header h1 {
  margin: 0;
  font-size: clamp(1.65rem, 3vw, 2.1rem);
  line-height: 1.25;
}

.history-panel {
  border: 1px solid var(--border);
  border-radius: var(--panel-radius);
  background: var(--surface);
  box-shadow: var(--panel-shadow);
}

.history-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 0.8rem 1rem;
  padding: 1rem;
  border-bottom: 1px solid var(--border);
}

.filter-field {
  display: grid;
  gap: 0.35rem;
  width: min(100%, 11rem);
}

.filter-field label {
  font-size: 0.9rem;
  font-weight: 600;
}

.filter-field select {
  width: 100%;
  height: 2rem;
  padding-inline: 0.65rem;
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
  color: var(--el-text-color-regular);
  background: var(--surface);
  font: inherit;
  font-size: 0.875rem;
}

.filter-field select:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.filter-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.6rem;
}

.filter-actions .el-button {
  margin-inline-start: 0;
}

.filter-error {
  width: 100%;
  margin: 0;
  color: var(--danger);
  font-size: 0.9rem;
}

.history-message {
  min-height: 12rem;
  padding: 1rem;
}

.history-message p {
  margin: 0 0 0.85rem;
}

.history-table-scroll {
  overflow-x: auto;
}

.history-table-scroll:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: -2px;
}

.history-table {
  width: 100%;
  min-width: 46rem;
  border-collapse: collapse;
  text-align: left;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.history-table th,
.history-table td {
  padding: 0.75rem 1rem;
}

.history-table thead {
  background: var(--background);
  color: var(--muted);
  font-size: 0.85rem;
}

.history-table td {
  color: var(--muted);
  font-size: 0.9rem;
}

.history-table tbody tr {
  border-top: 1px solid var(--border);
}

.history-table tbody tr:hover,
.history-table tbody tr:focus-within {
  background: var(--background);
}

.history-task-link {
  font-weight: 600;
}

.history-pagination {
  display: flex;
  justify-content: flex-end;
  padding: 0.85rem 1rem;
  border-top: 1px solid var(--border);
}

.history-pagination :deep(.el-pagination) {
  flex-wrap: wrap;
  row-gap: 0.6rem;
}

@media (max-width: 42rem) {
  .history-pagination {
    justify-content: flex-start;
  }
}
</style>
