import dayjs from 'dayjs'

/* 通用格式化工具 */

/** 金额：1234.5 -> 1,234.50 */
export function money(v, currency = 'CNY', withSymbol = false) {
  if (v === null || v === undefined || v === '') return '-'
  const n = Number(v)
  if (Number.isNaN(n)) return String(v)
  const s = n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  if (!withSymbol) return s
  return currency === 'CNY' || !currency ? `¥${s}` : `${currency} ${s}`
}

/** 日期：2026-11-24 */
export function date(v) {
  if (!v) return '-'
  const d = dayjs(v)
  return d.isValid() ? d.format('YYYY-MM-DD') : String(v)
}

/** 日期时间：2026-11-24 14:30 */
export function datetime(v, pattern = 'YYYY-MM-DD HH:mm') {
  if (!v) return '-'
  const d = dayjs(v)
  return d.isValid() ? d.format(pattern) : String(v)
}

/** 相对时间：3 分钟前 */
export function timeAgo(v) {
  if (!v) return '-'
  const d = dayjs(v)
  if (!d.isValid()) return String(v)
  const diff = dayjs().diff(d, 'minute')
  if (diff < 1) return '刚刚'
  if (diff < 60) return `${diff} 分钟前`
  const h = Math.floor(diff / 60)
  if (h < 24) return `${h} 小时前`
  const day = Math.floor(h / 24)
  if (day < 30) return `${day} 天前`
  return d.format('YYYY-MM-DD')
}

/** 相差天数（行程天数） */
export function dayCount(start, end) {
  if (!start || !end) return 0
  const s = dayjs(start)
  const e = dayjs(end)
  if (!s.isValid() || !e.isValid()) return 0
  return Math.max(e.diff(s, 'day') + 1, 0)
}

/** 百分比 */
export function percent(part, total, digits = 0) {
  if (!total) return '0%'
  return `${((Number(part) / Number(total)) * 100).toFixed(digits)}%`
}

/** 姓名首字（头像占位） */
export function initials(name) {
  return String(name || '?').trim().slice(0, 1)
}

/** 截断长文本 */
export function ellipsis(text, len = 60) {
  const s = String(text || '')
  return s.length > len ? `${s.slice(0, len)}…` : s
}

/** 金额比较：a > b */
export function gt(a, b) {
  return Number(a || 0) > Number(b || 0)
}

/** 本地存储草稿（页面间传参 fallback） */
export const storage = {
  set(key, val) {
    try {
      sessionStorage.setItem(key, JSON.stringify(val))
    } catch (e) {
      /* ignore */
    }
  },
  get(key) {
    try {
      const raw = sessionStorage.getItem(key)
      return raw ? JSON.parse(raw) : null
    } catch (e) {
      return null
    }
  },
  remove(key) {
    sessionStorage.removeItem(key)
  },
}