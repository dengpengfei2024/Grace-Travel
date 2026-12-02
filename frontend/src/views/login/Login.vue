<template>
  <div class="login-page">
    <div class="login-card">
      <!-- 左侧品牌说明区（纯色块，不使用渐变） -->
      <aside class="login-brand">
        <div class="brand-badge">TEA</div>
        <h1>差旅费用管理 Agent 平台</h1>
        <p class="brand-desc">差旅审批 · 智能报销 · 企业比价，一个平台闭环</p>

        <ul class="brand-points">
          <li>
            <icon-check-circle />
            <span>制度即代码：规则引擎判定，大模型只解释不决策</span>
          </li>
          <li>
            <icon-check-circle />
            <span>双模同源：快捷表单与 Agent 对话共用一份草稿</span>
          </li>
          <li>
            <icon-check-circle />
            <span>多供应商比价：报价快照 + 下单前二次校验</span>
          </li>
        </ul>

        <div class="brand-foot">
          <span>演示环境</span>
          <span class="dot"></span>
          <span>验证码固定 123456</span>
        </div>
      </aside>

      <!-- 右侧登录表单区 -->
      <section class="login-form-area">
        <h2 class="form-title">账号登录</h2>
        <p class="form-sub">请使用企业手机号 + 短信验证码登录</p>

        <a-form
          ref="formRef"
          :model="form"
          layout="vertical"
          :rules="rules"
          class="login-form"
          @submit-success="handleLogin"
        >
          <a-form-item field="phone" label="手机号" :validate-trigger="['change', 'blur']">
            <a-input
              v-model="form.phone"
              placeholder="请输入 11 位手机号"
              :max-length="11"
              allow-clear
              size="large"
            >
              <template #prefix>
                <icon-mobile />
              </template>
            </a-input>
          </a-form-item>

          <a-form-item field="code" label="验证码" :validate-trigger="['change', 'blur']">
            <div class="code-row">
              <a-input
                v-model="form.code"
                placeholder="6 位验证码"
                :max-length="6"
                allow-clear
                size="large"
              >
                <template #prefix>
                  <icon-safe />
                </template>
              </a-input>
              <a-button
                class="code-btn"
                size="large"
                :loading="sending"
                :disabled="countdown > 0"
                @click="handleSendCode"
              >
                {{ countdown > 0 ? `${countdown}s 后重发` : '获取验证码' }}
              </a-button>
            </div>
          </a-form-item>

          <a-button
            type="primary"
            html-type="submit"
            size="large"
            long
            :loading="submitting"
            class="submit-btn"
          >
            {{ submitting ? '登录中…' : '登 录' }}
          </a-button>
        </a-form>

        <a-divider class="demo-divider">演示账号（点击填充）</a-divider>

        <div class="demo-accounts">
          <a-tag
            v-for="acc in demoAccounts"
            :key="acc.phone"
            class="demo-tag"
            :color="acc.phone === form.phone ? 'arcoblue' : 'gray'"
            @click="fillAccount(acc)"
          >
            {{ acc.name }} · {{ acc.roleLabel }}
          </a-tag>
        </div>

        <p class="form-tip">
          演示账号手机号以 <span class="mono">13800000001~04</span> 开头，验证码固定
          <span class="mono">123456</span>
        </p>
      </section>
    </div>

    <footer class="login-footer">
      <span>© 2026 差旅费用管理 Agent 平台</span>
      <span class="sep">|</span>
      <span>Vue 3 + Arco Design Vue + Pinia</span>
      <span class="sep">|</span>
      <span>Spring Boot 3 + Spring AI</span>
    </footer>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { useAuthStore, ROLE_LABELS } from '@/stores/auth'
import { getDemoAccounts } from '@/api/modules/auth'

/**
 * 登录页：手机号 + 短信验证码
 * - Mock 环境验证码固定 123456（后端 sms-code 接口的 data.mockCode 会返回）
 * - 登录成功后写入 JWT 并跳回来源页
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const formRef = ref(null)
const form = reactive({ phone: '', code: '' })

const sending = ref(false)
const submitting = ref(false)
const countdown = ref(0)
let timer = null

const demoAccounts = ref([])

const rules = {
  phone: [
    { required: true, message: '请输入手机号' },
    { match: /^1[3-9]\d{9}$/, message: '手机号格式不正确' },
  ],
  code: [
    { required: true, message: '请输入验证码' },
    { match: /^\d{6}$/, message: '验证码为 6 位数字' },
  ],
}

const redirect = computed(() => {
  const r = route.query.redirect
  return typeof r === 'string' && r.startsWith('/') ? r : '/workbench'
})

/** 发送验证码：60 秒倒计时，防止连点 */
async function handleSendCode() {
  if (countdown.value > 0 || sending.value) return
  const err = await formRef.value?.validateField('phone')
  if (err) return

  sending.value = true
  try {
    const res = await auth.sendCode(form.phone)
    // 演示环境后端会返回 mockCode，直接回填方便一键体验
    if (res?.mockCode) form.code = String(res.mockCode)
    startCountdown(60)
  } catch (e) {
    // 错误提示已在 request 拦截器统一处理
  } finally {
    sending.value = false
  }
}

function startCountdown(seconds) {
  countdown.value = seconds
  clearInterval(timer)
  timer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) clearInterval(timer)
  }, 1000)
}

/** 登录：成功后跳转 */
async function handleLogin() {
  if (submitting.value) return
  submitting.value = true
  try {
    await auth.login(form.phone, form.code)
    Message.success(`欢迎回来，${auth.userName}`)
    await router.replace(redirect.value)
  } catch (e) {
    // 统一错误提示已处理
  } finally {
    submitting.value = false
  }
}

/** 点击演示账号标签：填充手机号与固定验证码 */
function fillAccount(acc) {
  form.phone = acc.phone
  form.code = '123456'
  formRef.value?.clearValidate?.()
}

onBeforeUnmount(() => clearInterval(timer))

// 页面初始化拉取演示账号列表（失败不阻塞登录）
getDemoAccounts()
  .then((res) => {
    const list = res?.accounts || []
    demoAccounts.value = list.map((a) => ({ ...a, roleLabel: ROLE_LABELS[a.role] || a.role }))
  })
  .catch(() => {})
</script>

<style scoped lang="less">
.login-page {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: #f2f3f5;
  padding: 32px 16px;
}

.login-card {
  width: 880px;
  max-width: 100%;
  display: flex;
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: 6px;
  overflow: hidden;
}

.login-brand {
  width: 340px;
  flex: 0 0 340px;
  background: var(--tea-primary);
  color: #fff;
  padding: 40px 32px;
  display: flex;
  flex-direction: column;
}

.brand-badge {
  width: 40px;
  height: 40px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.16);
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  letter-spacing: 1px;
  margin-bottom: 20px;
}

.login-brand h1 {
  margin: 0 0 10px;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
}

.brand-desc {
  margin: 0 0 28px;
  font-size: 13px;
  line-height: 20px;
  color: rgba(255, 255, 255, 0.78);
}

.brand-points {
  list-style: none;
  margin: 0;
  padding: 0;
  flex: 1;

  li {
    display: flex;
    gap: 8px;
    font-size: 13px;
    line-height: 20px;
    margin-bottom: 14px;
    color: rgba(255, 255, 255, 0.9);

    svg {
      flex: 0 0 14px;
      margin-top: 3px;
      opacity: 0.9;
    }
  }
}

.brand-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.72);
  padding-top: 16px;
  border-top: 1px solid rgba(255, 255, 255, 0.18);

  .dot {
    width: 4px;
    height: 4px;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.6);
  }
}

.login-form-area {
  flex: 1;
  padding: 40px 40px 32px;
  min-width: 0;
}

.form-title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.form-sub {
  margin: 6px 0 24px;
  font-size: 13px;
  color: var(--tea-text-3);
}

.code-row {
  display: flex;
  gap: 12px;
  width: 100%;
}

.code-btn {
  flex: 0 0 132px;
}

.submit-btn {
  margin-top: 8px;
}

.demo-divider {
  margin: 24px 0 14px;
  font-size: 12px;
  color: var(--tea-text-3);
}

.demo-accounts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.demo-tag {
  cursor: pointer;
  user-select: none;
}

.form-tip {
  margin: 16px 0 0;
  font-size: 12px;
  color: var(--tea-text-3);
  line-height: 18px;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  color: var(--tea-text-2);
}

.login-footer {
  margin-top: 20px;
  font-size: 12px;
  color: var(--tea-text-3);
  display: flex;
  align-items: center;
  gap: 8px;

  .sep {
    color: var(--tea-border);
  }
}
</style>