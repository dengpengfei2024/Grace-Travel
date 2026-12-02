/* Mock 公共工具：响应包装、错误、当前用户、分页 */

export function uuid(prefix = 'trace') {
  const r = Math.random().toString(16).slice(2, 10)
  return `${prefix}-${Date.now().toString(36)}-${r}`
}

/** 成功响应包装体（与后端 Result 保持一致） */
export function ok(data = null) {
  return { code: 0, message: 'ok', data, traceId: uuid() }
}

/** 失败响应包装体（HTTP 仍为 200，由 code 区分业务错误） */
export function fail(code, message, httpStatus = 200) {
  const body = { code, message, data: null, traceId: uuid() }
  // 前端 mock 不需要真实 HTTP 状态，保留字段方便排查
  Object.defineProperty(body, '__http', { value: httpStatus, enumerable: false })
  return body
}

/** mock 业务异常：handler 里 throw 即可被引擎转成 code 响应 */
export class MockError extends Error {
  constructor(code, message) {
    super(message)
    this.code = code
  }
}

/** 从 Authorization: Bearer mock.<phone>.<ts> 中解析当前用户 */
export function currentUser(authorization) {
  const token = String(authorization || '').replace(/^Bearer\s+/i, '')
  if (!token) return null
  // 兼容真实 JWT（三段式）与 mock token 两种格式
  if (token.startsWith('mock.')) {
    const phone = token.split('.')[1]
    return (window.__MOCK_DB__?.accounts || []).find((a) => a.phone === phone) || null
  }
  const parts = token.split('.')
  if (parts.length === 3) {
    try {
      const payload = JSON.parse(decodeURIComponent(escape(atob(parts[1].replace(/-/g, '+').replace(/_/g, '/')))))
      const phone = payload.phone || payload.sub
      return (window.__MOCK_DB__?.accounts || []).find((a) => a.phone === phone) || null
    } catch (e) {
      return null
    }
  }
  return null
}

/** 通用分页：返回 { list, total, page, size } */
export function paginate(list, query = {}) {
  const page = Number(query.page || 1)
  const size = Number(query.size || 20)
  const start = (page - 1) * size
  return {
    list: list.slice(start, start + size),
    total: list.length,
    page,
    size,
  }
}

/** 时间格式化：'2026-11-20 14:30:00' */
export function now(offsetMinutes = 0) {
  const d = new Date(Date.now() + offsetMinutes * 60 * 1000)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(
    d.getMinutes(),
  )}:${p(d.getSeconds())}`
}

/** 日期：'2026-11-20' */
export function today(offsetDays = 0) {
  const d = new Date(Date.now() + offsetDays * 86400000)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

/** 深拷贝，避免 handler 直接改到种子对象 */
export function clone(v) {
  return JSON.parse(JSON.stringify(v))
}