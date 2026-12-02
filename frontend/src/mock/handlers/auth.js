/* 认证域 Mock 接口：/auth/*（对应后端 AuthController） */
import { MockError, clone } from '../helpers'

const FIXED_CODE = '123456'

/** 角色 -> 权限点（与后端 AuthService.me 一致） */
const PERMISSIONS = {
  TENANT_ADMIN: ['*'],
  FINANCE: ['expense:approve', 'invoice:issue', 'supplement:create', 'policy:read'],
  APPROVER: ['approval:act', 'policy:read', 'trip:read'],
  EMPLOYEE: ['trip:create', 'expense:create', 'opinion:create'],
}

function toUser(acc) {
  const { id, name, phone, role, level, deptId, deptName, tenantId } = acc
  return { id, name, phone, role, level, deptId, deptName, tenantId }
}

function meView(acc) {
  return { ...toUser(acc), permissions: PERMISSIONS[acc.role] || [] }
}

export const routes = [
  {
    method: 'POST',
    path: '/auth/sms-code',
    auth: false,
    handler: ({ body, db }) => {
      const phone = String(body.phone || '')
      if (!/^1\d{10}$/.test(phone)) throw new MockError(30001, '手机号格式不正确')

      const last = db.smsLimits[phone] || 0
      const diff = Date.now() - last
      if (diff < 60000) {
        throw new MockError(30022, `60 秒内只能发送一次验证码（剩余 ${Math.ceil((60000 - diff) / 1000)}s）`)
      }
      db.smsLimits[phone] = Date.now()
      db.smsCodes[phone] = FIXED_CODE
      // 与后端保持一致：mock 模式回显验证码，方便一键演示
      return { expireIn: 300, retryAfter: 60, mockCode: FIXED_CODE }
    },
  },
  {
    method: 'POST',
    path: '/auth/login',
    auth: false,
    handler: ({ body, db }) => {
      const phone = String(body.phone || '')
      const code = String(body.code || '')
      if (code !== FIXED_CODE) throw new MockError(30001, '验证码错误') // 后端 ErrorCode.PARAM_INVALID

      const acc = db.accounts.find((a) => a.phone === phone)
      if (!acc) throw new MockError(30001, '该手机号不是企业成员，请使用演示账号登录')

      // mock token 结构：mock.<phone>.<时间戳>，helpers.currentUser 据此还原登录人
      const token = `mock.${phone}.${Date.now()}`
      return {
        accessToken: token,
        refreshToken: token + '.refresh',
        expiresIn: 7200,
        user: meView(acc),
      }
    },
  },
  {
    method: 'POST',
    path: '/auth/logout',
    handler: () => null,
  },
  {
    method: 'GET',
    path: '/auth/me',
    handler: ({ user }) => meView(user),
  },
  {
    method: 'GET',
    path: '/auth/demo-accounts',
    auth: false,
    handler: ({ db }) => ({
      login: '先 POST /api/v1/auth/sms-code 取验证码（mock 固定 123456）',
      accounts: db.accounts.map((a) => ({ phone: a.phone, role: a.role, name: a.name })),
    }),
  },
]

export default routes