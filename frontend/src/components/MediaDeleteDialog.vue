<script setup lang="ts">
import { ElButton, ElDialog } from 'element-plus'
import { ref, watch } from 'vue'
import { ApiError } from '@/api/http'
import { deleteMedia } from '@/api/media'
import type { MediaVO } from '@/types/media'
import { canDeleteMedia, mediaDeletingMessage, mediaMissingMessage, verifyMediaDeletion } from '@/utils/media-deletion'
import type { MediaDeletionResult } from '@/utils/media-deletion'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-dialog.css'
import 'element-plus/theme-chalk/el-overlay.css'

const target = defineModel<MediaVO | null>('media', { required: true })
const emit = defineEmits<{ resolved: [id: number, result: MediaDeletionResult] }>()

const phase = ref<'deleting' | 'checking' | null>(null)
const errorMessage = ref<string>('')

watch(target, () => {
  errorMessage.value = ''
})

function closeDialog(): void {
  if (!phase.value) {
    target.value = null
  }
}

function finish(id: number, result: MediaDeletionResult): void {
  if (target.value?.id === id) {
    target.value = null
    emit('resolved', id, result)
  }
}

async function handleDeletionError(id: number, error: ApiError): Promise<void> {
  if (error.code === 1006 || error.status === 404) {
    finish(id, { kind: 'missing', message: mediaMissingMessage })
    return
  }
  if (error.code === 2004) {
    finish(id, { kind: 'deleting', message: mediaDeletingMessage })
    return
  }
  if (error.code === 2204) {
    errorMessage.value = '该视频有排队中或执行中的分析任务，请等待任务结束后再删除。'
    return
  }

  const status = error.status
  if (error.code === 2002 || status === null || status === 408 || status >= 500 || (status >= 200 && status < 300)) {
    phase.value = 'checking'
    const result = await verifyMediaDeletion(id)
    const message = error.code === 5001
      ? '对象存储删除失败。'
      : status === null || status === 408 ? '删除请求未收到确认。' : error.message
    finish(id, { ...result, message: `${message} ${result.message}` })
    return
  }
  errorMessage.value = error.message
}

async function confirmDeletion(): Promise<void> {
  const media = target.value
  if (!media || phase.value || !canDeleteMedia(media.status)) {
    return
  }
  phase.value = 'deleting'
  errorMessage.value = ''
  try {
    await deleteMedia(media.id)
    finish(media.id, { kind: 'deleted', message: '视频已删除。' })
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (target.value?.id === media.id) {
      await handleDeletionError(media.id, error)
    }
  } finally {
    phase.value = null
  }
}
</script>

<template>
  <ElDialog :model-value="target !== null" title="删除视频" width="min(31rem, calc(100% - 2rem))" append-to-body
    :show-close="!phase" :close-on-click-modal="false" :close-on-press-escape="!phase"
    @update:model-value="closeDialog">
    <p class="delete-intro">删除「<strong>{{ target?.mediaName }}</strong>」会同时清除以下内容：</p>
    <ul class="delete-items">
      <li>MinIO 中的视频文件</li>
      <li>数据库中的媒体记录</li>
      <li>该视频关联的全部历史分析任务</li>
    </ul>
    <p class="delete-rule">有排队中或执行中的分析任务时，服务器会拒绝删除。</p>
    <p v-if="phase" class="notice delete-feedback" role="status">
      {{ phase === 'deleting' ? '正在删除视频…' : '正在重新查询视频状态…' }}
    </p>
    <p v-else-if="errorMessage" class="notice notice--error delete-feedback" role="alert">{{ errorMessage }}</p>
    <template #footer>
      <ElButton :disabled="!!phase" @click="closeDialog">取消</ElButton>
      <ElButton type="danger" :disabled="!!phase" :loading="!!phase" @click="confirmDeletion">确认删除</ElButton>
    </template>
  </ElDialog>
</template>

<style scoped>
.delete-intro {
  margin: 0;
  overflow-wrap: anywhere;
}

.delete-items {
  margin: 0.65rem 0;
  padding-inline-start: 1.25rem;
}

.delete-rule {
  margin: 0;
  color: var(--muted);
}

.delete-feedback {
  margin-top: 0.8rem;
}
</style>
