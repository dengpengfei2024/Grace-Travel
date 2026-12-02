<template>
  <a-layout class="app-layout">
    <!-- ==================== 左侧固定侧边栏 ==================== -->
    <a-layout-sider
      class="app-sider"
      :width="220"
      :collapsed-width="56"
      :collapsed="collapsed"
      collapsible
      :trigger="null"
      :hide-trigger="true"
    >
      <div class="brand" :class="{ 'is-collapsed': collapsed }">
        <div class="brand-logo">差</div>
        <div v-if="!collapsed" class="brand-text">
          <div class="brand-name">差旅费用 Agent</div>
          <div class="brand-sub">审批 · 报销 · 比价</div>
        </div>
      </div>

      <a-menu
        class="app-menu"
        :selected-keys="selectedKeys"
        :collapsed="collapsed"
        :auto-open-selected="true"
        @menu-item-click="onMenuClick"
      >
        <a-menu-item v-for="item in menuItems" :key="item.path">
          <template #icon>
            <component :is="item.icon" />
          </template>
          {{ item.title }}
        </a-menu-item>
      </a-menu>

      <div v-if="!collapsed" class="sider-footer">
        <span class="dot" :class="{ 'is-mock': isMock }"></span>
        <span>{{ isMock ? 'Mock 数据模式' : '真实后端模式' }}</span>
      </div>
    </a-layout-sider>

    <a-layout>
      <!-- ==================== 顶部栏 ==================== -->
      <a-layout-header class="app-header">
        <div class="header-left">
          <a-button type="text" class="collapse-btn" @click="collapsed = !collapsed">
            <template #icon>
              <icon-menu-unfold v-if="collapsed" />
              <icon-menu-fold v-else />
            </template>
          </a-button>
          <a-breadcrumb class="app-breadcrumb">
            <a-breadcrumb-item v-for="(m, i) in breadcrumbs" :key="i">{{ m }}</a-breadcrumb-item>
          </a-breadcrumb>
        </div>

        <div class="header-right">
          <a-tag :color="isMock ? 'orange' : 'green'" size="small">
            {{ isMock ? 'Mock' : 'Live' }}
          </a-tag>

          <!-- 演示用：快速切换身份，方便面试时展示不同角色视角 -->
          <a-dropdown trigger="click" position="br">
            <a-button type="text" size="small">
              <icon-swap />
              切换身份
            </a-button>
            <template #content>
              <a-doption
                v-for="acc in demoAccounts"
                :key="acc.phone"
                :disabled="acc.phone === auth.user?.phone"
                @click="switchAccount(acc)"
              >
                {{ acc.name }}（{{ acc.roleLabel }}）
              </a-doption>
            </template>
          </a-dropdown>

          <a-divider direction="vertical" />

          <a-dropdown trigger="click" position="br">
            <div class="user-entry">
              <a-avatar :size="28" class="user-avatar">{{ avatarText }}</a-avatar>
              <div class="user-meta">
                <span class="user-name">{{ auth.userName }}</span>
                <span class="user-role">{{ auth.roleLabel }}</span>
              </div>
              <icon-down class="user-arrow" />
            </div>
            <template #content>
              <a-dgroup title="账号信息">
                <div class="account-panel">
                  <div>手机号：{{ auth.user?.phone || '-' }}</div>
                  <div>部门：{{ auth.deptName || '-' }}</div>
                  <div>角色：{{ auth.roleLabel }}</div>
                </div>
              </a-dgroup>
              <a-doption @click="handleLogout">
                <template #icon><icon-poweroff /></template>
                退出登录
              </a-doption>
            </template>
          </a-dropdown>
        </div>
      </a-layout-header>

      <!-- ==================== 主业务内容区 ==================== -->
      <a-layout-content class="app-content">
        <router-view v-slot="{ Component }">
          <component :is="Component" />
        </router-view>
      </a-layout-content>
    </a-layout>
  </a-layout>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import { useAuthStore, ROLE_LABELS } from '@/stores/auth'
import { USE_MOCK } from '@/api/request'
import { getDemoAccounts } from '@/api/modules/auth'

/**
 * 全局布局：标准后台三栏结构
 * 左侧固定侧边栏（可折叠） + 顶部栏（面包屑/身份切换） + 中间主内容区
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const collapsed = ref(false)
const isMock = USE_MOCK
const demoAccounts = ref([])

/** 菜单项：从路由表推导，按角色过滤，隐藏 hidden 项 */
const menuItems = computed(() => {
  const root = router.options.routes.find((r) => r.path === '/')
  const children = root?.children || []
  return children
    .filter((r) => !r.meta?.hidden)
    .filter((r) => !r.meta?.roles || auth.hasRole(r.meta.roles))
    .map((r) => ({
      path: `/${r.path}`,
      title: r.meta?.title || r.name,
      icon: r.meta?.icon || 'IconApps',
    }))
})

/** 当前高亮菜单：详情页通过 meta.activeMenu 回指父级 */
const selectedKeys = computed(() => {
  const active = route.meta?.activeMenu || route.path
  return [active]
})

/** 面包屑 */
const breadcrumbs = computed(() => {
  const list = route.matched.filter((r) => r.meta?.title).map((r) => r.meta.title)
  return list.length ? list : ['工作台']
})

const avatarText = computed(() => (auth.userName || 'U').slice(0, 1))

function onMenuClick(key) {
  if (key !== route.path) router.push(key)
}

async function handleLogout() {
  Modal.confirm({
    title: '确认退出登录？',
    content: '退出后需要重新用手机号 + 验证码登录。',
    okText: '退出',
    cancelText: '取消',
    onOk: async () => {
      await auth.logout()
      Message.success('已退出登录')
      router.replace('/login')
    },
  })
}

/** 演示账号快速切换：退出当前账号 → 用演示手机号直接登录 */
async function switchAccount(acc) {
  try {
    await auth.logout()
    await auth.login(acc.phone, acc.code || '123456')
    Message.success(`已切换为 ${acc.name}（${acc.roleLabel}）`)
    router.replace('/workbench')
  } catch (e) {
    Message.error('切换身份失败：' + (e.message || '未知错误'))
  }
}

onMounted(async () => {
  try {
    const res = await getDemoAccounts()
    const accounts = res?.accounts || []
    demoAccounts.value = accounts.map((a) => ({
      ...a,
      roleLabel: ROLE_LABELS[a.role] || a.role,
      code: '123456',
    }))
  } catch (e) {
    // 演示账号接口失败不影响主流程
  }
})
</script>

<style scoped lang="less">
.app-layout {
  height: 100vh;
  overflow: hidden;
}

.app-sider {
  background: #fff;
  border-right: 1px solid var(--tea-border);
  display: flex;
  flex-direction: column;
}

.brand {
  height: 56px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid var(--tea-split);
  overflow: hidden;
  white-space: nowrap;
}

.brand.is-collapsed {
  padding: 0 14px;
}

.brand-logo {
  width: 28px;
  height: 28px;
  flex: 0 0 28px;
  border-radius: 6px;
  background: var(--tea-primary);
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}

.brand-name {
  font-size: 14px;
  font-weight: 600;
  line-height: 18px;
  color: var(--tea-text-1);
}

.brand-sub {
  font-size: 11px;
  color: var(--tea-text-3);
  line-height: 14px;
}

.app-menu {
  flex: 1;
  overflow-y: auto;
  padding: 8px 0;
  border-right: none;
}

.sider-footer {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 16px;
  font-size: 12px;
  color: var(--tea-text-3);
  border-top: 1px solid var(--tea-split);
}

.sider-footer .dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--tea-success);
}

.sider-footer .dot.is-mock {
  background: var(--tea-warning);
}

.app-header {
  height: 56px;
  background: #fff;
  border-bottom: 1px solid var(--tea-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px 0 8px;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.collapse-btn {
  color: var(--tea-text-2);
}

.app-breadcrumb :deep(.arco-breadcrumb-item) {
  font-size: 13px;
  color: var(--tea-text-3);
}

.app-breadcrumb :deep(.arco-breadcrumb-item:last-child) {
  color: var(--tea-text-1);
  font-weight: 500;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.user-entry {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  padding: 4px 8px;
  border-radius: 4px;

  &:hover {
    background: var(--tea-split);
  }
}

.user-avatar {
  background: var(--tea-primary-light);
  color: var(--tea-primary);
  font-size: 13px;
  font-weight: 600;
}

.user-meta {
  display: flex;
  flex-direction: column;
  line-height: 15px;
}

.user-name {
  font-size: 13px;
  color: var(--tea-text-1);
}

.user-role {
  font-size: 11px;
  color: var(--tea-text-3);
}

.user-arrow {
  font-size: 12px;
  color: var(--tea-text-3);
}

.account-panel {
  padding: 8px 12px;
  font-size: 13px;
  line-height: 22px;
  color: var(--tea-text-2);
}

.app-content {
  overflow-y: auto;
  background: var(--tea-bg);
}
</style>