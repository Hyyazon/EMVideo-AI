<script setup lang="ts">
import { ElTag } from 'element-plus'
import type { TagProps } from 'element-plus'
import { MediaStatus } from '@/types/media'
import 'element-plus/theme-chalk/el-tag.css'

defineProps<{ status: MediaStatus }>()

const statusTags = {
  [MediaStatus.UPLOADING]: { label: '上传中', type: 'warning' },
  [MediaStatus.AVAILABLE]: { label: '可用', type: 'success' },
  [MediaStatus.FAILED]: { label: '上传失败', type: 'danger' },
  [MediaStatus.DELETING]: { label: '删除中', type: 'info' },
} satisfies Record<MediaStatus, { label: string; type: TagProps['type'] }>
</script>

<template>
  <ElTag :type="statusTags[status].type" effect="light" round disable-transitions>
    {{ statusTags[status].label }}
  </ElTag>
</template>

<style scoped>
.el-tag.el-tag--success {
  --el-tag-text-color: #24683b;
}

.el-tag.el-tag--warning {
  --el-tag-text-color: #7b520c;
}

.el-tag.el-tag--danger {
  --el-tag-text-color: var(--danger);
}

.el-tag.el-tag--info {
  --el-tag-text-color: var(--muted);
}
</style>
