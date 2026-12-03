<script setup lang="ts">
import { ElButton, ElConfigProvider, ElEmpty, ElPagination, ElSkeleton } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { ApiError } from '@/api/http'
import { getMediaPage } from '@/api/media'
import MediaDeleteDialog from '@/components/MediaDeleteDialog.vue'
import MediaStatusTag from '@/components/MediaStatusTag.vue'
import MediaUploadDialog from '@/components/MediaUploadDialog.vue'
import type { PageResult } from '@/types/common'
import { MediaStatus } from '@/types/media'
import type { MediaPageQuery, MediaVO } from '@/types/media'
import { formatFileSize } from '@/utils/format-file-size'
import { formatDuration, formatUploadTime } from '@/utils/format-media'
import { canDeleteMedia, verifyMediaDeletion } from '@/utils/media-deletion'
import type { MediaDeletionResult } from '@/utils/media-deletion'
import 'element-plus/es/components/pagination/style/css'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-empty.css'
import 'element-plus/theme-chalk/el-skeleton.css'
import 'element-plus/theme-chalk/el-skeleton-item.css'

const pageSizes: number[] = [10, 20, 50]
const query = shallowRef<Required<MediaPageQuery>>({ pageNum: 1, pageSize: 10 })
const page = shallowRef<PageResult<MediaVO> | null>(null)
const loading = ref<boolean>(true)
const requestError = shallowRef<ApiError | null>(null)
const uploadOpen = ref<boolean>(false)
const uploadNotice = shallowRef<
  { kind: 'success'; media: MediaVO } | { kind: 'uncertain'; fileName: string; message: string } | null
>(null)
const deleteTarget = shallowRef<MediaVO | null>(null)
const deletionNotice = shallowRef<{ id: number; kind: MediaDeletionResult['kind']; message: string } | null>(null)
const checkingDeletion = ref<boolean>(false)
let latestRequest: number = 0

async function loadPage(nextQuery: Required<MediaPageQuery>): Promise<void> {
  const requestId = ++latestRequest
  query.value = nextQuery
  loading.value = true
  requestError.value = null

  try {
    const result = await getMediaPage(nextQuery)
    if (requestId === latestRequest) {
      if (!result.records.length && result.current > 1) {
        const previous = Math.min(result.current - 1, Math.max(1, Math.ceil(result.total / result.size)))
        await loadPage({ pageNum: previous, pageSize: result.size })
        return
      }
      page.value = result
      query.value = { pageNum: result.current, pageSize: result.size }
    }
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (requestId === latestRequest) {
      requestError.value = error
    }
  } finally {
    if (requestId === latestRequest) {
      loading.value = false
    }
  }
}

function changePage(pageNum: number): void {
  if (pageNum !== query.value.pageNum) {
    void loadPage({ pageNum, pageSize: query.value.pageSize })
  }
}

function changePageSize(pageSize: number): void {
  if (pageSize !== query.value.pageSize) {
    void loadPage({ pageNum: 1, pageSize })
  }
}

function openUpload(): void {
  uploadNotice.value = null
  uploadOpen.value = true
}

function refreshAfterUpload(): void {
  uploadOpen.value = false
  void loadPage({ pageNum: 1, pageSize: query.value.pageSize })
}

function showUploadSuccess(media: MediaVO): void {
  uploadNotice.value = { kind: 'success', media }
  refreshAfterUpload()
}

function reviewUploadResult(fileName: string, message: string): void {
  uploadNotice.value = { kind: 'uncertain', fileName, message }
  refreshAfterUpload()
}

function applyDeletionResult(id: number, result: MediaDeletionResult): void {
  if (result.kind !== 'present' && uploadNotice.value?.kind === 'success' && uploadNotice.value.media.id === id) {
    uploadNotice.value = null
  }
  deletionNotice.value = { id, kind: result.kind, message: result.message }
  void loadPage(query.value)
}

async function checkDeletionStatus(): Promise<void> {
  const notice = deletionNotice.value
  if (!notice || checkingDeletion.value) {
    return
  }
  checkingDeletion.value = true
  try {
    const result = await verifyMediaDeletion(notice.id)
    if (deletionNotice.value === notice) {
      applyDeletionResult(notice.id, result)
    }
  } finally {
    checkingDeletion.value = false
  }
}

onMounted(() => loadPage(query.value))
onUnmounted(() => {
  latestRequest += 1
})
</script>

<template>
  <section aria-labelledby="video-library-title" class="video-library">
    <header class="library-header">
      <div>
        <h1 id="video-library-title">视频资源库</h1>
        <p>管理已上传的视频素材</p>
      </div>
      <ElButton type="primary" :disabled="uploadNotice?.kind === 'uncertain'" @click="openUpload">上传视频</ElButton>
    </header>

    <p v-if="uploadNotice?.kind === 'success'" class="notice library-upload-notice" role="status">
      上传成功：
      <RouterLink :to="{ name: 'video-detail', params: { id: uploadNotice.media.id } }">
        {{ uploadNotice.media.mediaName }}
      </RouterLink>
    </p>
    <div v-else-if="uploadNotice?.kind === 'uncertain'" class="notice library-upload-notice">
      <p role="alert">无法确认「{{ uploadNotice.fileName }}」的上传结果。{{ uploadNotice.message }}</p>
      <p>请在资源库核对服务器记录，确认有需要时再重新上传。</p>
      <ElButton :disabled="loading || !!requestError" @click="uploadNotice = null">我已核对</ElButton>
    </div>
    <MediaUploadDialog v-model="uploadOpen" @uploaded="showUploadSuccess" @uncertain="reviewUploadResult" />
    <MediaDeleteDialog v-model:media="deleteTarget" @resolved="applyDeletionResult" />

    <div v-if="deletionNotice" class="notice library-deletion-notice">
      <MediaStatusTag v-if="deletionNotice.kind === 'deleting'" :status="MediaStatus.DELETING" />
      <span role="status">{{ deletionNotice.message }}</span>
      <ElButton v-if="deletionNotice.kind === 'deleting' || deletionNotice.kind === 'unverified'" size="small"
        :loading="checkingDeletion" @click="checkDeletionStatus">重新查询状态</ElButton>
    </div>

    <div class="library-panel">
      <div v-if="loading" class="library-loading" role="status">
        <p>正在加载视频…</p>
        <ElSkeleton :rows="3" animated aria-hidden="true" />
      </div>
      <div v-else-if="requestError" class="library-error">
        <p class="notice notice--error" role="alert">{{ requestError.message }}</p>
        <ElButton @click="loadPage(query)">重试</ElButton>
      </div>
      <ElEmpty v-else-if="!page?.records.length" :description="page?.total ? '当前页暂无视频' : '暂无视频'" />
      <div v-else class="library-table-scroll" role="region" aria-label="视频列表" tabindex="0">
        <table class="library-table">
          <thead>
            <tr>
              <th scope="col">视频名称</th>
              <th scope="col">时长</th>
              <th scope="col">文件大小</th>
              <th scope="col">上传时间</th>
              <th scope="col">状态</th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="media in page.records" :key="media.id">
              <th scope="row" class="media-name">{{ media.mediaName }}</th>
              <td>{{ formatDuration(media.durationMs) }}</td>
              <td>{{ formatFileSize(media.fileSize) }}</td>
              <td><time :datetime="media.createTime">{{ formatUploadTime(media.createTime) }}</time></td>
              <td><MediaStatusTag :status="media.status" /></td>
              <td>
                <div class="row-actions">
                  <RouterLink class="detail-link" :to="{ name: 'video-detail', params: { id: media.id } }"
                    :aria-label="`查看详情：${media.mediaName}`">查看详情</RouterLink>
                  <ElButton type="danger" link :aria-label="`删除：${media.mediaName}`"
                    :disabled="!canDeleteMedia(media.status) || !!deleteTarget
                      || (deletionNotice?.kind === 'unverified' && deletionNotice.id === media.id)"
                    @click="deleteTarget = media">删除</ElButton>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <nav v-if="page" class="library-pagination" aria-label="视频列表分页">
        <ElConfigProvider :locale="zhCn">
          <ElPagination :current-page="query.pageNum" :page-size="query.pageSize" :total="page.total"
            :page-sizes="pageSizes" :pager-count="5" layout="total, sizes, prev, pager, next" background
            @update:current-page="changePage" @update:page-size="changePageSize" />
        </ElConfigProvider>
      </nav>
    </div>
  </section>
</template>

<style scoped>
.video-library {
  min-width: 0;
}

.library-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.9rem;
  margin-bottom: 1.5rem;
}

.library-header h1 {
  margin: 0;
  font-size: clamp(1.65rem, 3vw, 2.1rem);
  line-height: 1.25;
}

.library-header p {
  margin: 0.45rem 0 0;
  color: var(--muted);
}

.library-upload-notice {
  margin-bottom: 1rem;
  overflow-wrap: anywhere;
}

.library-upload-notice p {
  margin: 0 0 0.55rem;
}

.library-deletion-notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem;
  margin-bottom: 1rem;
}

.library-panel {
  border: 1px solid var(--border);
  border-radius: var(--panel-radius);
  background: var(--surface);
  box-shadow: var(--panel-shadow);
}

.library-loading,
.library-error {
  min-height: 12rem;
  padding: 1.25rem;
}

.library-loading p {
  margin: 0 0 1rem;
  color: var(--muted);
}

.library-error .el-button {
  margin-top: 0.85rem;
}

.library-table-scroll {
  overflow-x: auto;
  border-start-start-radius: var(--panel-radius);
  border-start-end-radius: var(--panel-radius);
}

.library-table-scroll:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.library-table {
  width: 100%;
  min-width: 43rem;
  border-collapse: collapse;
  text-align: left;
}

.library-table th,
.library-table td {
  padding: 0.9rem 1rem;
}

.library-table thead {
  background: var(--background);
  color: var(--muted);
  font-size: 0.85rem;
  white-space: nowrap;
}

.library-table tbody tr {
  border-top: 1px solid var(--border);
}

.media-name {
  width: 34%;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.library-table td {
  color: var(--muted);
  font-size: 0.9rem;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.detail-link {
  font-weight: 600;
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 0.85rem;
}

.library-pagination {
  display: flex;
  justify-content: flex-end;
  padding: 0.95rem 1rem;
  border-top: 1px solid var(--border);
}

.library-pagination :deep(.el-pagination) {
  flex-wrap: wrap;
  row-gap: 0.6rem;
}

@media (max-width: 42rem) {
  .library-pagination {
    justify-content: flex-start;
  }
}
</style>
