import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'element-plus/theme-chalk/src/index.scss'
import './assets/main.scss'
import App from './App.vue'
import router from './router'

createApp(App).use(createPinia()).use(router).mount('#app')
