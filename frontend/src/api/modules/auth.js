import { http } from '@/api/request'

/* 认证相关接口（对应后端 module/auth） */

/** 发送短信验证码（Mock 环境固定 123456） */
export function sendSmsCode(phone, scene = 'LOGIN') {
  return http.post('/auth/sms-code', { phone, scene }, { silent: true })
}

/** 手机号 + 验证码登录 */
export function login(phone, code, device = 'PC_WEB') {
  return http.post('/auth/login', { phone, code, device }, { silent: true })
}

/** 登出：使 token 版本失效 */
export function logout() {
  return http.post('/auth/logout', {}, { silent: true })
}

/** 当前登录人信息与权限 */
export function getMe() {
  return http.get('/auth/me', undefined, { silent: true })
}

/** 演示账号说明（无需登录） */
export function getDemoAccounts() {
  return http.get('/auth/demo-accounts', undefined, { silent: true })
}