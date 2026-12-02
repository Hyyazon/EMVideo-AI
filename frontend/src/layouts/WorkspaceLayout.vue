<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BrandMark from '@/components/BrandMark.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const isVideoSection = computed(() => route.name === 'videos' || route.name === 'video-detail')

async function logout(): Promise<void> {
  auth.clearSession()
  await router.replace({ name: 'login' })
}
</script>

<template>
  <div class="workspace">
    <header class="workspace-header">
      <div class="workspace-header__content">
        <RouterLink class="workspace-header__brand" :to="{ name: 'videos' }"><BrandMark /></RouterLink>
        <div class="workspace-header__account">
          <span class="workspace-header__username">{{ auth.username }}</span>
          <button class="button-subtle" type="button" @click="logout">退出登录</button>
        </div>
      </div>
    </header>
    <div class="workspace-body">
      <nav class="workspace-nav" aria-label="工作台导航">
        <RouterLink class="workspace-nav__link" :class="{ 'workspace-nav__link--active': isVideoSection }"
          :to="{ name: 'videos' }">视频库</RouterLink>
        <RouterLink class="workspace-nav__link" active-class="workspace-nav__link--active"
          :to="{ name: 'analysis-history' }">分析历史</RouterLink>
      </nav>
      <main class="workspace-content">
        <RouterView />
      </main>
    </div>
  </div>
</template>

<style scoped>
.workspace-header {
  border-bottom: 1px solid var(--border);
  background: var(--surface);
}

.workspace-header__content {
  display: flex;
  min-height: 4.15rem;
  max-width: 88rem;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  margin-inline: auto;
  padding-inline: var(--page-gutter);
}

.workspace-header__brand {
  display: inline-flex;
  text-decoration: none;
}

.workspace-header__account {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 0.75rem;
}

.workspace-header__username {
  overflow: hidden;
  color: var(--muted);
  font-size: 0.92rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-body {
  display: grid;
  max-width: 88rem;
  min-height: calc(100dvh - 4.2rem);
  grid-template-columns: 13rem minmax(0, 1fr);
  margin-inline: auto;
}

.workspace-nav {
  display: flex;
  flex-direction: column;
  gap: 0.35rem;
  padding: 1.5rem 1rem;
  border-inline-end: 1px solid var(--border);
  background: var(--surface);
}

.workspace-nav__link {
  padding: 0.6rem 0.75rem;
  border-radius: 0.6rem;
  color: var(--muted);
  font-size: 0.95rem;
  font-weight: 600;
  text-decoration: none;
}

.workspace-nav__link:hover,
.workspace-nav__link--active {
  background: var(--accent-soft);
  color: var(--accent-ink);
}

.workspace-content {
  padding: clamp(1.5rem, 4vw, 2.75rem) var(--page-gutter);
}

@media (max-width: 42rem) {
  .workspace-body {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: auto 1fr;
  }

  .workspace-nav {
    flex-flow: row wrap;
    padding: 0.65rem var(--page-gutter);
    border-inline-end: 0;
    border-bottom: 1px solid var(--border);
  }
}
</style>
