<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { register } from '@/api/auth'
import { ApiError } from '@/api/http'
import AuthCredentialsForm from '@/components/AuthCredentialsForm.vue'
import AuthLayout from '@/layouts/AuthLayout.vue'
import type { UserRegisterDTO } from '@/types/auth'

const route = useRoute()
const router = useRouter()
const pending = ref(false)
const requestError = ref('')

async function signUp(credentials: UserRegisterDTO): Promise<void> {
  pending.value = true
  requestError.value = ''
  try {
    await register(credentials)
    await router.replace({ name: 'login', query: { registered: '1', redirect: route.query.redirect } })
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
  <AuthLayout title="创建账号">
    <AuthCredentialsForm submit-label="注册" password-autocomplete="new-password"
      :pending="pending" :request-error="requestError" @submit="signUp" />
    <template #footer>
      已有账号？<RouterLink :to="{ name: 'login', query: { redirect: route.query.redirect } }">前往登录</RouterLink>
    </template>
  </AuthLayout>
</template>
