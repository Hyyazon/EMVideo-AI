import { createPinia } from 'pinia'
import { createApp } from 'vue'
import App from './App.vue'
import { installAuthentication } from '@/api/http'
import { createAppRouter } from '@/router'
import { loginLocation } from '@/router/redirects'
import { useAuthStore } from '@/stores/auth'
import 'element-plus/theme-chalk/base.css'
import '@/styles/global.css'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)

const auth = useAuthStore(pinia)
auth.restoreSession()
const router = createAppRouter(auth)

installAuthentication({
  getToken: () => auth.token,
  onUnauthorized: () => {
    auth.clearSession()
    const current = router.currentRoute.value
    // 从公开路由进入工作台时，由当前导航守卫返回登录页。
    if (current.meta.requiresAuth) {
      void router.replace(loginLocation(current.fullPath, 'expired'))
    }
  },
})

app.use(router)
app.mount('#app')
