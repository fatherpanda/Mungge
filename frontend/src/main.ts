import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import { setUnauthorizedHandler } from './api/client'
import { useAuthStore } from './stores/auth'
import { initPwaInstallListeners, registerServiceWorker } from './composables/usePwaInstall'
import { i18n } from './i18n'
import './styles/main.css'

initPwaInstallListeners()
registerServiceWorker()

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(i18n)
app.use(router)

const authStore = useAuthStore(pinia)
setUnauthorizedHandler(() => {
  authStore.clearSession()
  const current = router.currentRoute.value
  if (current.path !== '/login') {
    const raw = current.fullPath
    const safeRedirect =
      typeof raw === 'string' &&
      raw.startsWith('/') &&
      !raw.startsWith('//') &&
      !raw.startsWith('/login')
        ? raw
        : undefined
    void router.push({
      path: '/login',
      query: safeRedirect ? { redirect: safeRedirect } : undefined,
    })
  }
})

app.mount('#app')
