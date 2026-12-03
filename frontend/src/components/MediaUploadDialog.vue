<script setup lang="ts">
import type { AxiosProgressEvent } from 'axios'
import { ElButton, ElDialog, ElProgress, ElUpload } from 'element-plus'
import type { UploadInstance, UploadProps } from 'element-plus'
import { ref, shallowRef, watch } from 'vue'
import { ApiError } from '@/api/http'
import { uploadMedia } from '@/api/media'
import type { MediaVO } from '@/types/media'
import { formatFileSize } from '@/utils/format-file-size'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-dialog.css'
import 'element-plus/theme-chalk/el-overlay.css'
import 'element-plus/theme-chalk/el-progress.css'
import 'element-plus/theme-chalk/el-upload.css'

const open = defineModel<boolean>({ required: true })
const emit = defineEmits<{
  uploaded: [media: MediaVO]
  uncertain: [fileName: string, message: string]
}>()

const MAX_FILE_SIZE = 104_857_600
const uploadErrors: Readonly<Partial<Record<number, string>>> = {
  1000: '服务器未接受该文件。请选择非空的 MP4，文件大小不超过 100 MiB，文件名最多 255 个字符。',
  2002: '相同文件正在上传，请稍后查看资源库。',
  2004: '相同文件正在删除，请稍后重试。',
  2101: '视频格式无效，请选择有效的 MP4 文件。',
  2102: '视频时长超过 5 分钟，请剪短后重新选择。',
  2103: '文件不包含视频流，请重新选择。',
  2104: '文件大小超过 100 MiB，请选择较小的视频。',
  2202: '服务器无法读取视频信息，请检查视频是否完整。',
}

const picker = shallowRef<UploadInstance | null>(null)
const selectedFile = shallowRef<File | null>(null)
const errorMessage = ref<string>('')
const uploading = ref<boolean>(false)
const percentage = ref<number | null>(null)

watch(open, (visible) => {
  if (visible) {
    selectedFile.value = null
    errorMessage.value = ''
    percentage.value = null
  }
})

function validateFile(file: File): string {
  if (file.size === 0) {
    return '文件为空，请重新选择。'
  }
  if (file.size > MAX_FILE_SIZE) {
    return '文件大小不能超过 100 MiB。'
  }
  if (!file.name.toLowerCase().endsWith('.mp4') || file.type.toLowerCase() !== 'video/mp4') {
    return '请选择 MP4 视频文件。'
  }
  if (file.name.length > 255) {
    return '文件名最多 255 个字符，请缩短后重新选择。'
  }
  return ''
}

const selectFile: NonNullable<UploadProps['onChange']> = (file): void => {
  if (uploading.value || !file.raw) {
    return
  }
  // 由弹窗持有已选文件，清空选择器记录后可直接替换文件。
  picker.value?.clearFiles()
  const validationError = validateFile(file.raw)
  errorMessage.value = validationError
  selectedFile.value = validationError ? null : file.raw
}

function updateProgress(event: AxiosProgressEvent): void {
  if (event.total && event.total > 0) {
    percentage.value = Math.min(100, Math.floor((event.loaded / event.total) * 100))
  }
}

function needsUploadReview(error: ApiError): boolean {
  if (error.code === 2202 || error.code === 7001) {
    return false
  }
  const status = error.status
  return status === null || status === 408 || status >= 500 || (status >= 200 && status < 300)
}

async function submitUpload(): Promise<void> {
  const file = selectedFile.value
  if (!file || uploading.value) {
    return
  }
  uploading.value = true
  percentage.value = null
  errorMessage.value = ''
  try {
    const media = await uploadMedia(file, updateProgress)
    emit('uploaded', media)
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (needsUploadReview(error)) {
      emit('uncertain', file.name, error.message)
    } else {
      errorMessage.value = error.status === 413
        ? '服务器拒绝了过大的文件，请选择较小的视频。'
        : (uploadErrors[error.code ?? 0] ?? error.message)
    }
  } finally {
    uploading.value = false
  }
}

function beforeClose(done: () => void): void {
  if (!uploading.value) {
    done()
  }
}

function cancelUpload(): void {
  if (!uploading.value) {
    open.value = false
  }
}
</script>

<template>
  <ElDialog v-model="open" title="上传视频" width="min(32rem, calc(100% - 2rem))" append-to-body destroy-on-close
    :show-close="!uploading" :close-on-click-modal="false" :close-on-press-escape="!uploading" :before-close="beforeClose">
    <div class="upload-body">
      <ElUpload ref="picker" accept=".mp4,video/mp4" :auto-upload="false" :show-file-list="false"
        :limit="1" :disabled="uploading" :on-change="selectFile">
        <ElButton :disabled="uploading">{{ selectedFile ? '重新选择' : '选择视频' }}</ElButton>
        <template #tip>
          <p class="upload-hint">MP4，最大 100 MiB，最长 5 分钟。</p>
        </template>
      </ElUpload>
      <div v-if="selectedFile" class="selected-file">
        <strong>{{ selectedFile.name }}</strong>
        <span>{{ formatFileSize(selectedFile.size) }}</span>
      </div>
      <div v-if="uploading" class="upload-progress" role="status">
        <p>{{ percentage === 100 ? '文件已传输，服务器正在校验并保存…' : '正在传输文件…' }}</p>
        <ElProgress :percentage="percentage ?? 0" :indeterminate="percentage === null"
          :show-text="percentage !== null" />
      </div>
      <p v-if="errorMessage" class="notice notice--error" role="alert">{{ errorMessage }}</p>
    </div>
    <template #footer>
      <ElButton :disabled="uploading" @click="cancelUpload">取消</ElButton>
      <ElButton type="primary" :disabled="!selectedFile || uploading" :loading="uploading" @click="submitUpload">
        开始上传
      </ElButton>
    </template>
  </ElDialog>
</template>

<style scoped>
.upload-body {
  display: grid;
  gap: 1rem;
}

.upload-hint,
.upload-progress p {
  margin: 0.55rem 0 0;
  color: var(--muted);
}

.upload-progress p {
  margin: 0 0 0.5rem;
}

.selected-file {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 1rem;
  padding: 0.7rem 0.85rem;
  border: 1px solid var(--border);
  border-radius: 0.55rem;
  background: var(--background);
  color: var(--text);
  overflow-wrap: anywhere;
}

.selected-file span {
  color: var(--muted);
  white-space: nowrap;
}
</style>
