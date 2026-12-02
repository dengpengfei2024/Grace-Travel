/* 认证域种子数据：演示账号（与后端 sql/seed.sql 一致） */
export default function authSeed() {
  return {
    accounts: [
      {
        id: 1001,
        name: '王管理',
        phone: '13800000001',
        role: 'TENANT_ADMIN',
        level: 'P8',
        deptId: 10,
        deptName: '综合管理部',
        tenantId: 1,
      },
      {
        id: 1002,
        name: '赵财务',
        phone: '13800000002',
        role: 'FINANCE',
        level: 'P7',
        deptId: 20,
        deptName: '财务部',
        tenantId: 1,
      },
      {
        id: 1003,
        name: '李经理',
        phone: '13800000003',
        role: 'APPROVER',
        level: 'P7',
        deptId: 30,
        deptName: '研发一部',
        tenantId: 1,
      },
      {
        id: 1004,
        name: '张三',
        phone: '13800000004',
        role: 'EMPLOYEE',
        level: 'P5',
        deptId: 30,
        deptName: '研发一部',
        tenantId: 1,
      },
      {
        id: 1005,
        name: '李四',
        phone: '13800000005',
        role: 'EMPLOYEE',
        level: 'P5',
        deptId: 30,
        deptName: '研发一部',
        tenantId: 1,
      },
    ],
    // 验证码节流表（phone -> 上次发送时间戳）
    smsLimits: {},
    smsCodes: {},
  }
}