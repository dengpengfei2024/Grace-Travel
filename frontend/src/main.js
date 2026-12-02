import { createApp } from 'vue'
import ArcoVue from '@arco-design/web-vue'
import ArcoVueIcon from '@arco-design/web-vue/es/icon'
import '@arco-design/web-vue/dist/arco.css'

import App from './App.vue'
import router from './router'
import pinia from './stores'
import './styles/index.less'

// 说明：Arco Design Vue 2.59 的 Message 没有全局 config()，如需改默认时长，
// 在各调用处传 { duration } 即可（见 src/api/request.js 的错误提示）。
const app = createApp(App)

app.use(pinia)
app.use(router)
app.use(ArcoVue) // UI 库固定 Arco Design Vue，主色 #165DFF（Arco 默认 arcoblue-6 即该色）
app.use(ArcoVueIcon)

app.mount('#app')