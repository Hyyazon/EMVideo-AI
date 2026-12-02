<script setup lang="ts">
import WorkspacePlaceholder from '@/components/WorkspacePlaceholder.vue'

defineProps<{ id: string }>()
</script>

<template>
  <WorkspacePlaceholder title="视频详情" :description="`视频 ID ${id}。播放和分析操作将在下一阶段接入。`">
    <RouterLink class="detail-back" :to="{ name: 'videos' }">返回视频库</RouterLink>
  </WorkspacePlaceholder>
</template>

<style scoped>
.detail-back {
  display: inline-block;
  margin-top: 0.85rem;
}
</style>
