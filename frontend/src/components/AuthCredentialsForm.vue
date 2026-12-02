<script setup lang="ts">
import { ElButton, ElInput } from 'element-plus'
import { ref } from 'vue'
import type { UserLoginDTO } from '@/types/auth'
import 'element-plus/theme-chalk/el-button.css'
import 'element-plus/theme-chalk/el-input.css'

const props = defineProps<{
  submitLabel: string
  passwordAutocomplete: 'current-password' | 'new-password'
  pending: boolean
  requestError: string
}>()

const emit = defineEmits<{ submit: [credentials: UserLoginDTO] }>()
const username = ref('')
const password = ref('')
const validationError = ref('')

function submit(): void {
  if (props.pending) {
    return
  }
  validationError.value = ''
  if (!username.value.trim() || username.value.length < 4 || username.value.length > 32) {
    validationError.value = '用户名需要填写 4–32 个字符。'
    return
  }
  if (!password.value.trim() || password.value.length < 8 || password.value.length > 32) {
    validationError.value = '密码需要填写 8–32 个字符。'
    return
  }
  if (new TextEncoder().encode(password.value).length > 72) {
    validationError.value = '密码的 UTF-8 编码不能超过 72 字节。'
    return
  }
  emit('submit', { username: username.value, password: password.value })
}
</script>

<template>
  <form class="credentials" novalidate @submit.prevent="submit">
    <div class="credentials__field">
      <label for="username">用户名</label>
      <ElInput id="username" v-model="username" name="username" autocomplete="username" :maxlength="32"
        placeholder="输入用户名" size="large" :disabled="pending" />
    </div>
    <div class="credentials__field">
      <label for="password">密码</label>
      <ElInput id="password" v-model="password" name="password" type="password" :autocomplete="passwordAutocomplete"
        :maxlength="32" placeholder="输入密码" size="large" show-password :disabled="pending" />
    </div>
    <p v-if="validationError || requestError" class="notice notice--error" role="alert">
      {{ validationError || requestError }}
    </p>
    <ElButton class="credentials__submit" type="primary" native-type="submit" :loading="pending">
      {{ submitLabel }}
    </ElButton>
  </form>
</template>

<style scoped>
.credentials {
  display: grid;
  gap: 1.2rem;
}

.credentials__field {
  display: grid;
  gap: 0.45rem;
}

.credentials__field label {
  color: var(--text);
  font-size: 0.9rem;
  font-weight: 650;
}

.credentials__submit {
  width: 100%;
  min-height: 2.75rem;
  margin-top: 0.15rem;
  font-size: 0.95rem;
  font-weight: 650;
}
</style>
