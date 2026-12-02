import { createRouter, createWebHistory } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import pinia from '@/stores'
import { useAuthStore } from '@/stores/auth'

const APP_TITLE = import.meta.env.VITE_APP_TITLE || '差旅费用管理 Agent 平台'

/**
 * 路由表
 * meta 说明：
 *  - title    页面标题 / 菜单名 / 面包屑
 *  - icon     Arco 图标组件名（侧边栏渲染用）
 *  - roles    允许访问的角色，空表示全部登录用户
 *  - hidden   不在侧边栏展示（详情页等）
 *  - public   免登录
 *  - activeMenu 详情页高亮哪个父级菜单
 */
const routes = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/Login.vue'),
    meta: { title: '登录', public: true, hidden: true },
  },
  {
    path: '/',
    component: () => import('@/layouts/BasicLayout.vue'),
    redirect: '/workbench',
    children: [
      {
        path: 'workbench',
        name: 'Workbench',
        component: () => import('@/views/workbench/Workbench.vue'),
        meta: { title: '工作台', icon: 'IconDashboard' },
      },
      {
        path: 'trips',
        name: 'TripList',
        component: () => import('@/views/trip/TripList.vue'),
        meta: { title: '我的差旅', icon: 'IconSend' },
      },
      {
        path: 'trips/:id',
        name: 'TripDetail',
        component: () => import('@/views/trip/TripDetail.vue'),
        meta: { title: '差旅详情', hidden: true, activeMenu: '/trips' },
      },
      {
        path: 'drafts/:id',
        name: 'DraftEdit',
        component: () => import('@/views/draft/DraftEdit.vue'),
        meta: { title: '草稿编辑', hidden: true, activeMenu: '/workbench' },
      },
      {
        path: 'approvals',
        name: 'ApprovalWorkbench',
        component: () => import('@/views/approval/ApprovalWorkbench.vue'),
        meta: {
          title: '审批待办',
          icon: 'IconCheckCircle',
          roles: ['APPROVER', 'FINANCE', 'TENANT_ADMIN'],
        },
      },
      {
        path: 'expenses/reports',
        name: 'ReportList',
        component: () => import('@/views/expense/ReportList.vue'),
        meta: { title: '我的报销', icon: 'IconFile' },
      },
      {
        path: 'expenses/reports/:id',
        name: 'ReportDetail',
        component: () => import('@/views/expense/ReportDetail.vue'),
        meta: { title: '报销单详情', hidden: true, activeMenu: '/expenses/reports' },
      },
      {
        path: 'policy-qa',
        name: 'PolicyQa',
        component: () => import('@/views/policy/PolicyQa.vue'),
        meta: { title: '制度问答', icon: 'IconBook' },
      },
      {
        path: 'templates/trip',
        name: 'TripTemplate',
        component: () => import('@/views/template/TripTemplate.vue'),
        meta: { title: '行程模板', icon: 'IconApps' },
      },
      {
        path: 'ops/monitor',
        name: 'OpsMonitor',
        component: () => import('@/views/ops/OpsMonitor.vue'),
        meta: { title: '运维监控', icon: 'IconSettings', roles: ['TENANT_ADMIN'] },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/error/NotFound.vue'),
    meta: { title: '页面不存在', public: true, hidden: true },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

/** 全局前置守卫：登录态校验 + 角色校验 + 用户信息懒加载 */
router.beforeEach(async (to) => {
  const auth = useAuthStore(pinia)

  if (to.meta?.public) {
    // 已登录访问登录页，直接回工作台
    if (to.path === '/login' && auth.isLogged) return { path: '/workbench' }
    return true
  }

  if (!auth.isLogged) {
    return { path: '/login', query: to.fullPath !== '/' ? { redirect: to.fullPath } : {} }
  }

  // 有 token 但缺用户信息（刷新页面 / 直接输 URL）时补拉一次
  if (!auth.user) {
    const me = await auth.ensureUser()
    if (!me) return { path: '/login', query: { redirect: to.fullPath } }
  }

  // 角色校验（后端还会再校验一次，这里只做前端体验拦截）
  const roles = to.meta?.roles
  if (roles && roles.length > 0 && !auth.hasRole(roles)) {
    Message.warning('当前账号无权访问该页面')
    return { path: '/workbench' }
  }

  return true
})

router.afterEach((to) => {
  document.title = to.meta?.title ? `${to.meta.title} · ${APP_TITLE}` : APP_TITLE
})

export default router