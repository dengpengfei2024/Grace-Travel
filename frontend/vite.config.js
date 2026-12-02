import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

// Vite 配置：本地开发通过 /api 代理转发到 Spring Boot（默认 127.0.0.1:8080）
// 由于后端所有接口都在 /api/v1 下，这里只代理 /api 前缀，避免跨域
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const target = env.VITE_API_TARGET || 'http://127.0.0.1:8080'

  return {
    plugins: [vue()],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    server: {
      host: '127.0.0.1',
      port: 5173,
      open: false,
      // 忽略编辑器/工具产生的临时目录（否则 Windows 上会 EBUSY 崩溃）
      watch: {
        ignored: [
          '**/node_modules/**',
          '**/.git/**',
          '**/dist*/**',
          '**/.*.tmpdir/**',
          '**/*.tmp',
          '**/.*.tmp',
        ],
      },
      proxy: {
        // 真实后端联调时生效（VITE_USE_MOCK=false）
        '/api': {
          target,
          changeOrigin: true,
          // SSE 长连接需要关闭代理缓冲
          configure: (proxy) => {
            proxy.on('proxyRes', (proxyRes) => {
              if (String(proxyRes.headers['content-type'] || '').includes('text/event-stream')) {
                proxyRes.headers['cache-control'] = 'no-cache'
              }
            })
          },
        },
      },
    },
    css: {
      preprocessorOptions: {
        less: { javascriptEnabled: true },
      },
    },
    build: {
      outDir: 'dist',
      chunkSizeWarningLimit: 1800,
      rollupOptions: {
        output: {
          manualChunks: {
            vendor: ['vue', 'vue-router', 'pinia', 'axios', 'dayjs'],
            arco: ['@arco-design/web-vue'],
          },
        },
      },
    },
  }
})