<script setup lang="ts">
defineProps<{ title: string; description: string }>()
</script>

<template>
  <section aria-labelledby="workspace-title">
    <h1 id="workspace-title">{{ title }}</h1>
    <div class="workspace-panel">
      <p>{{ description }}</p>
      <slot />
    </div>
  </section>
</template>

<style scoped>
h1 {
  margin: 0 0 1.1rem;
  font-size: clamp(1.45rem, 3vw, 2rem);
}

.workspace-panel {
  padding: 1.4rem;
  border: 1px solid var(--border);
  border-radius: var(--panel-radius);
  background: var(--surface);
}

.workspace-panel p {
  margin: 0;
  color: var(--muted);
}
</style>
