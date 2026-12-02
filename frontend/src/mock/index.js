/* =====================================================================
 * Mock 引擎入口
 * - 通过 import.meta.glob 自动聚合 src/mock/handlers/*.js，新增业务域只需加一个文件
 * - 严格模拟后端响应包装体 { code, message, data, traceId }
 * - 命中顺序：按注册顺序，支持 /trips/:id 这类路径参数
 * 关闭 mock：pnpm dev:real（VITE_USE_MOCK=false）
 * ===================================================================== */

import { db, resetDb } from './db'
import { ok, fail, uuid, currentUser } from './helpers'

const modules = import.meta.glob('./handlers/*.js', { eager: true })

/** @type {Array<{method:string,path:string,handler:Function,delay?:number,auth?:boolean}>} */
const routes = []
Object.keys(modules)
  .sort() // 保证 /trips/:id 与 /trips 的注册顺序稳定
  .forEach((key) => {
    const mod = modules[key] || {}
    const list = mod.routes || mod.default || []
    if (Array.isArray(list)) routes.push(...list)
  })

/** 路径匹配：支持 :param 占位 */
function matchPath(pattern, path) {
  const pSeg = pattern.split('/').filter(Boolean)
  const uSeg = path.split('/').filter(Boolean)
  if (pSeg.length !== uSeg.length) return null
  const params = {}
  for (let i = 0; i < pSeg.length; i++) {
    const p = pSeg[i]
    if (p.startsWith(':')) {
      params[p.slice(1)] = decodeURIComponent(uSeg[i])
    } else if (p !== uSeg[i]) {
      return null
    }
  }
  return params
}

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

/** 统一模拟网络延迟：默认 120~260ms，写操作稍慢，便于观察 loading */
function pickDelay(route) {
  if (typeof route.delay === 'number') return route.delay
  return 120 + Math.floor(Math.random() * 140)
}

/**
 * 供 request.js 调用的 mock 分发器
 * @returns {Promise<{code:number,message:string,data:any,traceId:string}>}
 */
export async function mockDispatch({ url, method, data, params, headers = {} }) {
  const path = String(url || '').split('?')[0]
  const m = String(method || 'GET').toUpperCase()

  for (const route of routes) {
    if (String(route.method || 'GET').toUpperCase() !== m) continue
    const matched = matchPath(route.path, path)
    if (!matched) continue

    await delay(pickDelay(route))

    // 鉴权校验（默认所有接口都需要登录，登录/演示账号接口显式 auth:false）
    const user = currentUser(headers.Authorization || '')
    if (route.auth !== false && !user) {
      return fail(10001, '未登录或登录已过期', 401)
    }

    const ctx = {
      path,
      method: m,
      params: matched,
      query: params || {},
      body: data || {},
      headers,
      user,
      db,
      reset: resetDb,
    }

    try {
      const result = await route.handler(ctx)
      // handler 可直接返回业务数据，也可返回 { __raw: 包装体 } 精细控制
      if (result && typeof result === 'object' && '__raw' in result) return result.__raw
      return ok(result)
    } catch (e) {
      if (e && typeof e === 'object' && 'code' in e) {
        return { code: e.code, message: e.message || '业务异常', data: null, traceId: uuid('trace') }
      }
      // eslint-disable-next-line no-console
      console.error('[mock] handler error', route.path, e)
      return fail(500, `Mock 处理异常: ${e?.message || e}`)
    }
  }

  // 未实现接口：显式报错，避免联调时"静默成功"掩盖问题
  // eslint-disable-next-line no-console
  console.warn(`[mock] 未实现的接口: ${m} ${path}`)
  // 记录到 window，供自动化自检脚本（scripts/e2e-check.mjs）统计覆盖率缺口
  if (typeof window !== 'undefined') {
    window.__MOCK_MISSES__ = window.__MOCK_MISSES__ || []
    window.__MOCK_MISSES__.push(`${m} ${path}`)
  }
  return fail(404, `Mock 未实现接口：${m} ${path}`)
}

export { db }
export default { mockDispatch }