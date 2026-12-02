import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

// vitest 独立配置：复用 @ 别名、加载 .vue 单文件组件、jsdom 环境
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./tests/setup.js'],
    include: ['tests/**/*.spec.js'],
    testTimeout: 20000,
    server: {
      deps: {
        inline: ['@arco-design/web-vue'],
      },
    },
  },
})