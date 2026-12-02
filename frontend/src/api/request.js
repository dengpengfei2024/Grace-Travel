import axios from 'axios'
import { Message } from '@arco-design/web-vue'

/* =====================================================================
 * 统一网络层
 * 1) 后端统一返回 { code, message, data, traceId }，HTTP 状态始终 200
 * 2) code === 0 视为成功，直接把 data 交给业务层；code !== 0 抛出 BizError
 * 3) 全局错误提示只在这里做一次（err._reported 去重），页面可用 { silent: true } 关闭
 * 4) 鉴权：JWT Bearer Token（登录后写 localStorage，刷新页面不丢）
 * 5) 写操作自动带 Idempotency-Key，配合后端幂等缓存，防止重复提交
 * 6) Mock 开关：VITE_USE_MOCK=true 时走 src/mock，接口层代码零改动
 * ===================================================================== */

export const USE_MOCK = String(import.meta.env.VITE_USE_MOCK) === 'true'
export const BASE_URL = import.meta.env.VITE_API_BASE || '/api/v1'
export const TOKEN_KEY = 'tea_token'
export const USER_KEY = 'tea_user'

/** 业务错误（HTTP 200 但 code !== 0） */
export class BizError extends Error {
  constructor(code, message, traceId = '') {
    super(message || '请求失败')
    this.name = 'BizError'
    this.code = code
    this.traceId = traceId
  }
}

/** 最近一次请求的 traceId，排障用（运维面板 / 错误弹窗展示） */
export const lastTrace = { traceId: '' }

/** 简易 UUID：用于 Idempotency-Key / clientMsgId */
export function uuid(prefix = '') {
  const s = 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0
    const v = c === 'x' ? r : (r & 0x3) | 0x8
    return v.toString(16)
  })
  return prefix ? `${prefix}_${s}` : s
}

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function clearAuthStorage() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

/* ---------------------------------------------------------------------
 * axios 实例 + 拦截器
 * ------------------------------------------------------------------- */
const service = axios.create({
  baseURL: BASE_URL,
  timeout: 30000,
  headers: { 'Content-Type': 'application/json' },
})

// 请求拦截器：注入鉴权头、幂等键、链路 ID
service.interceptors.request.use(
  (config) => {
    const token = getToken()
    if (token) config.headers.Authorization = `Bearer ${token}`
    if (config.idempotencyKey) {
      config.headers['Idempotency-Key'] =
        typeof config.idempotencyKey === 'string' ? config.idempotencyKey : uuid('idem')
    }
    config.headers['X-Client'] = 'tea-agent-web'
    config.metadata = { start: Date.now() }
    return config
  },
  (error) => Promise.reject(error),
)

// 响应拦截器（真实后端）：统一解包 + 统一错误
service.interceptors.response.use(
  (response) => {
    if (response.config?.responseType === 'blob') return response
    return normalizeEnvelope(response.data, response.config)
  },
  (error) => {
    // HTTP 层错误（网络断开、超时、502 等）：转成统一 BizError
    return Promise.reject(toNetworkError(error))
  },
)

/** 解包后端统一响应体 */
function normalizeEnvelope(body, config = {}) {
  if (!body || typeof body !== 'object') {
    throw new BizError(-1, '响应格式异常：不是合法的 JSON 包装体')
  }
  if (typeof body.code === 'number') {
    lastTrace.traceId = body.traceId || ''
    if (body.code === 0) return body.data
    throw new BizError(body.code, body.message, body.traceId)
  }
  // 兼容个别直出结构（如文件下载、第三方回调）
  return body
}

function toNetworkError(error) {
  const status = error?.response?.status
  let msg = '网络异常，请检查后端服务是否启动'
  if (error?.code === 'ECONNABORTED' || String(error?.message || '').includes('timeout')) {
    msg = '请求超时（供应商/大模型响应较慢时可重试）'
  } else if (status === 401) {
    msg = '登录已过期，请重新登录'
  } else if (status === 403) {
    msg = '没有权限访问该资源'
  } else if (status === 404) {
    msg = '接口不存在（请确认后端已启动且版本匹配）'
  } else if (status >= 500) {
    msg = `服务端异常（HTTP ${status}）`
  }
  const err = new BizError(status || -1, msg, error?.response?.data?.traceId || '')
  err.httpStatus = status
  return err
}

/** 未登录处理：清缓存 + 跳登录页（保留回跳地址） */
function handleUnauthorized() {
  clearAuthStorage()
  const current = window.location.hash ? window.location.hash.slice(1) : window.location.pathname
  if (window.location.pathname.startsWith('/login')) return
  import('@/router').then(({ default: router }) => {
    router.replace({ path: '/login', query: current && current !== '/' ? { redirect: current } : {} })
  })
}

/** 统一错误处理：这里只提示一次，业务层 catch 后仍可拿到错误对象 */
export function handleError(err, config = {}) {
  if (!err || err._reported) return err
  err._reported = true
  if (config.silent) return err

  const code = err.code
  if (code === 10001 || code === 401 || code === 10002) {
    Message.warning('登录已过期，请重新登录')
    handleUnauthorized()
    return err
  }
  if (code === -1 || err.httpStatus) {
    Message.error(err.message || '网络异常')
    return err
  }
  Message.error(err.message || '操作失败')
  return err
}

/* ---------------------------------------------------------------------
 * 对业务层暴露的唯一入口
 *   request({ url, method, data, params, silent, idempotencyKey, responseType })
 *   返回 Promise<data>（已解包）
 * ------------------------------------------------------------------- */
export async function request(options = {}) {
  const {
    url,
    method = 'GET',
    data,
    params,
    silent = false,
    idempotencyKey = ['POST', 'PUT', 'PATCH', 'DELETE'].includes(String(method).toUpperCase()),
    responseType,
    timeout,
    config = {},
  } = options

  const cfg = { url, method, data, params, idempotencyKey, responseType, timeout, silent, ...config }

  try {
    if (USE_MOCK) {
      // Mock 模式：动态加载，生产构建不会打包 mock 代码
      const { mockDispatch } = await import('@/mock')
      const envelope = await mockDispatch({
        url,
        method: String(method).toUpperCase(),
        data,
        params,
        headers: { Authorization: `Bearer ${getToken()}` },
      })
      if (responseType === 'blob') return envelope
      return normalizeEnvelope(envelope, cfg)
    }
    return await service.request(cfg)
  } catch (err) {
    // 业务错误（code !== 0）与网络错误都在此统一提示
    handleError(err, cfg)
    throw err
  }
}

/* 语义化快捷方法 */
export const http = {
  get: (url, params, opt = {}) => request({ url, method: 'GET', params, ...opt }),
  post: (url, data, opt = {}) => request({ url, method: 'POST', data, ...opt }),
  put: (url, data, opt = {}) => request({ url, method: 'PUT', data, ...opt }),
  patch: (url, data, opt = {}) => request({ url, method: 'PATCH', data, ...opt }),
  del: (url, data, opt = {}) => request({ url, method: 'DELETE', data, ...opt }),
  download: (url, params, opt = {}) =>
    request({ url, method: 'GET', params, responseType: 'blob', ...opt }),
}

export default request