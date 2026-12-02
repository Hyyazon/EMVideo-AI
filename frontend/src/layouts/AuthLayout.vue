<script setup lang="ts">
import BrandMark from '@/components/BrandMark.vue'

defineProps<{ title: string }>()
</script>

<template>
  <div class="auth-layout">
    <header class="auth-header">
      <div class="auth-header__content"><BrandMark /></div>
    </header>
    <main class="auth-main">
      <div class="auth-intro">
        <p class="auth-intro__title">视频分析工作台</p>
        <p class="auth-intro__description">统一管理视频资源，查看语音转录、摘要与关键知识点。</p>
      </div>
      <section class="auth-panel" aria-labelledby="auth-title">
        <h1 id="auth-title">{{ title }}</h1>
        <slot />
        <div class="auth-panel__footer"><slot name="footer" /></div>
      </section>
    </main>
  </div>
</template>

<style scoped>
.auth-layout {
  min-height: 100dvh;
}

.auth-header {
  border-bottom: 1px solid var(--border);
  background: var(--surface);
}

.auth-header__content {
  display: flex;
  min-height: 4.15rem;
  max-width: 74rem;
  align-items: center;
  margin-inline: auto;
  padding-inline: var(--page-gutter);
}

.auth-main {
  display: grid;
  max-width: 65rem;
  min-height: calc(100dvh - 4.2rem);
  grid-template-columns: minmax(0, 1fr) minmax(21rem, 26rem);
  align-content: center;
  align-items: center;
  gap: clamp(2rem, 8vw, 6rem);
  margin-inline: auto;
  padding: 3rem var(--page-gutter) 5rem;
}

.auth-intro__title {
  max-width: 12em;
  margin: 0;
  font-size: clamp(2rem, 4.8vw, 3.4rem);
  font-weight: 750;
  letter-spacing: -0.06em;
  line-height: 1.18;
}

.auth-intro__description {
  max-width: 24em;
  margin: 1.05rem 0 0;
  color: var(--muted);
  font-size: 1.05rem;
  line-height: 1.7;
}

.auth-panel {
  min-width: 0;
  padding: clamp(1.35rem, 5vw, 2.25rem);
  border: 1px solid var(--border);
  border-radius: var(--panel-radius);
  background: var(--surface);
  box-shadow: var(--panel-shadow);
}

.auth-panel h1 {
  margin: 0 0 1.55rem;
  font-size: 1.65rem;
  line-height: 1.25;
}

.auth-panel__footer {
  margin-top: 1.4rem;
  padding-top: 1.15rem;
  border-top: 1px solid var(--border);
  color: var(--muted);
  font-size: 0.92rem;
}

@media (max-width: 44rem) {
  .auth-main {
    max-width: 31rem;
    min-height: auto;
    grid-template-columns: 1fr;
    gap: 1.55rem;
    padding-block: 2.4rem 3rem;
  }

  .auth-intro__description {
    margin-top: 0.55rem;
  }
}
</style>
