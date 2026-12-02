import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import * as authApi from '@/api/modules/auth'
import { TOKEN_KEY, USER_KEY } from '@/api/request'

/** 角色 -> 中文名（后端角色枚举） */
export const ROLE_LABELS = {
  TENANT_ADMIN: '租户管理员',
  FINANCE: '财务',
  APPROVER: '审批人',
  EMPLOYEE: '员工',
}

/**
 * 全局鉴权 Store
 * - token / 用户信息持久化到 localStorage，刷新不掉登录
 * - 角色权限用于路由守卫 + 菜单过滤 + 按钮级控制
 */
export const useAuthStore = defineStore('auth', () => {
  const token = ref(localStorage.getItem(TOKEN_KEY) || '')
  const user = ref(safeParse(localStorage.getItem(USER_KEY)))
  const loadingMe = ref(false)

  const isLogged = computed(() => !!token.value)
  const role = computed(() => user.value?.role || user.value?.roles?.[0] || '')
  const roleLabel = computed(() => ROLE_LABELS[role.value] || role.value || '-')
  const userName = computed(() => user.value?.name || user.value?.realName || user.value?.nickname || '未登录')
  const userId = computed(() => user.value?.userId || user.value?.id || null)
  const deptName = computed(() => {
    const u = user.value || {}
    return u.deptName || (u.deptId ? `部门 #${u.deptId}` : '')
  })

  /** 是否拥有任一角色；roles 为空表示不限制 */
  function hasRole(roles) {
    if (!roles || roles.length === 0) return true
    const mine = user.value?.roles?.length ? user.value.roles : [role.value]
    return roles.some((r) => mine.includes(r))
  }

  /** 发送验证码（60 秒节流由页面倒计时控制） */
  async function sendCode(phone) {
    const res = await authApi.sendSmsCode(phone)
    Message.success(res?.mockCode ? `验证码已发送（演示环境固定 ${res.mockCode}）` : '验证码已发送')
    return res
  }

  /** 登录：拿到 token 后立即拉取当前用户 */
  async function login(phone, code) {
    const res = await authApi.login(phone, code)
    // 兼容后端返回 accessToken / token 两种命名
    token.value = res?.accessToken || res?.token || ''
    if (!token.value) throw new Error('登录响应缺少 token')
    localStorage.setItem(TOKEN_KEY, token.value)
    await fetchMe()
    return res
  }

  /** 拉取当前登录人信息 */
  async function fetchMe() {
    if (!token.value) return null
    loadingMe.value = true
    try {
      const me = await authApi.getMe()
      user.value = me
      localStorage.setItem(USER_KEY, JSON.stringify(me))
      return me
    } finally {
      loadingMe.value = false
    }
  }

  /** 登出：先通知后端失效 token，再清本地 */
  async function logout() {
    try {
      await authApi.logout()
    } catch (e) {
      // 后端不可用也要能退出，忽略异常
    } finally {
      reset()
    }
  }

  function reset() {
    token.value = ''
    user.value = null
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  }

  /** 供路由守卫使用：有 token 但没用户信息时补拉一次 */
  async function ensureUser() {
    if (!token.value) return null
    if (user.value) return user.value
    try {
      return await fetchMe()
    } catch (e) {
      reset()
      return null
    }
  }

  return {
    token,
    user,
    loadingMe,
    isLogged,
    role,
    roleLabel,
    userName,
    userId,
    deptName,
    hasRole,
    sendCode,
    login,
    fetchMe,
    logout,
    reset,
    ensureUser,
  }
})

function safeParse(str) {
  try {
    return str ? JSON.parse(str) : null
  } catch (e) {
    return null
  }
}