<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '@/api/http'
import AuthCredentialsForm from '@/components/AuthCredentialsForm.vue'
import AuthLayout from '@/layouts/AuthLayout.vue'
import { postLoginLocation } from '@/router/redirects'
import { useAuthStore } from '@/stores/auth'
import type { UserLoginDTO } from '@/types/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const pending = ref(false)
const requestError = ref('')

const notice = computed(() => {
  if (route.query.registered === '1') {
    return '账号已创建，请登录。'
  }
  switch (route.query.reason) {
    case 'expired': return '会话已失效，请重新登录。'
    case 'forbidden': return '当前会话无法访问工作台，你可以登录其他账号。'
    case 'unavailable': return '暂时无法校验会话，请确认后端已启动。'
    default: return ''
  }
})

async function signIn(credentials: UserLoginDTO): Promise<void> {
  pending.value = true
  requestError.value = ''
  try {
    await auth.signIn(credentials)
    await router.replace(postLoginLocation(router, route.query.redirect))
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    requestError.value = error.message
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <AuthLayout title="登录">
    <p v-if="notice && !requestError" class="notice auth-notice" role="status">{{ notice }}</p>
    <AuthCredentialsForm submit-label="登录" password-autocomplete="current-password"
      :pending="pending" :request-error="requestError" @submit="signIn" />
    <template #footer>
      还没有账号？<RouterLink :to="{ name: 'register', query: { redirect: route.query.redirect } }">创建账号</RouterLink>
    </template>
  </AuthLayout>
</template>
