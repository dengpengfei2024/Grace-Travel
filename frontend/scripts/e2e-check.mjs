/**
 * 端到端自检脚本（CDP 驱动 headless Chrome）
 *
 * 覆盖三层验证：
 *  1) 页面渲染：13 个路由逐个打开，断言关键文案 + 无控制台错误 + 无未实现 mock 接口
 *  2) 登录交互：真实点击登录（手机号 + 验证码）
 *  3) 业务链路：双模同源（表单 -> 槽位）、SSE 对话（工具调用 + 打字机）、审批列表
 *
 * 前置：已启动 dev server（默认 127.0.0.1:5173）+ Chrome 带 --remote-debugging-port=9222
 * 用法：node scripts/e2e-check.mjs
 */
import { writeFileSync, mkdirSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = dirname(fileURLToPath(import.meta.url))
const OUT_DIR = join(__dirname, '..', 'docs', 'screenshots')
const BASE = process.env.E2E_BASE || 'http://127.0.0.1:5173'
const CDP = process.env.CDP_ENDPOINT || 'http://127.0.0.1:9222'

mkdirSync(OUT_DIR, { recursive: true })

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function newTarget(url = 'about:blank') {
  const res = await fetch(`${CDP}/json/new?${encodeURIComponent(url)}`, { method: 'PUT' })
  if (!res.ok) throw new Error(`创建标签页失败：HTTP ${res.status}`)
  return res.json()
}

class Cdp {
  constructor(ws) {
    this.ws = ws
    this.id = 0
    this.pending = new Map()
    this.consoleErrors = []
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data)
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id)
        this.pending.delete(msg.id)
        if (msg.error) reject(new Error(JSON.stringify(msg.error)))
        else resolve(msg.result)
        return
      }
      if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
        this.consoleErrors.push(
          'console.error: ' + msg.params.args.map((a) => a.value ?? a.description ?? a.type).join(' '),
        )
      }
      if (msg.method === 'Runtime.exceptionThrown') {
        const d = msg.params.exceptionDetails
        this.consoleErrors.push('exception: ' + (d.exception?.description || d.text))
      }
      if (msg.method === 'Log.entryAdded' && msg.params.entry.level === 'error') {
        const e = msg.params.entry
        if (!/favicon/.test(e.text)) this.consoleErrors.push(`log: ${e.text} ${e.url || ''}`)
      }
    })
  }

  send(method, params = {}) {
    const id = ++this.id
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject })
      this.ws.send(JSON.stringify({ id, method, params }))
      setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id)
          reject(new Error(`CDP timeout: ${method}`))
        }
      }, 40000)
    })
  }

  async evaluate(expression) {
    const res = await this.send('Runtime.evaluate', {
      expression,
      returnByValue: true,
      awaitPromise: true,
    })
    if (res.exceptionDetails) {
      throw new Error(res.exceptionDetails.exception?.description || 'evaluate failed')
    }
    return res.result?.value
  }

  async text() {
    return this.evaluate('document.body.innerText || ""')
  }

  async shot(name) {
    const { data } = await this.send('Page.captureScreenshot', { format: 'png' })
    const file = join(OUT_DIR, `${name}.png`)
    writeFileSync(file, Buffer.from(data, 'base64'))
    return file
  }
}

async function connect(wsUrl) {
  const ws = new WebSocket(wsUrl)
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true })
    ws.addEventListener('error', reject, { once: true })
  })
  return new Cdp(ws)
}

const results = []
const flows = []

function record(name, path, cdp, { expect = [], mockMisses = [], textLen = 0, bodyText = '' } = {}) {
  const errors = [...new Set(cdp.consoleErrors)]
  const missing = expect.filter((t) => !bodyText.includes(t))
  const ok = errors.length === 0 && missing.length === 0 && mockMisses.length === 0 && textLen > 40
  results.push({ name, path, ok, errors, missing, mockMisses, textLen })
  console.log(
    `[${ok ? 'PASS' : 'FAIL'}] ${name.padEnd(20)} ${path}  (len=${textLen}` +
      `${missing.length ? `, missing=${missing.join('/')}` : ''}` +
      `${mockMisses.length ? `, mockMiss=${mockMisses.join(';')}` : ''})`,
  )
  errors.forEach((e) => console.log('        - ' + e))
}

async function open(cdp, path, wait = 2400) {
  cdp.consoleErrors.length = 0
  await cdp.send('Page.navigate', { url: BASE + path })
  await sleep(wait)
}

async function readState(cdp) {
  const text = await cdp.text()
  const misses = await cdp.evaluate('window.__MOCK_MISSES__ ? window.__MOCK_MISSES__.slice() : []')
  return { text, misses: [...new Set(misses)] }
}

async function checkPages(cdp) {
  // 1) 登录页（未登录态）
  await open(cdp, '/login', 2000)
  {
    const { text, misses } = await readState(cdp)
    record('登录页', '/login', cdp, {
      expect: ['账号登录', '演示账号', '123456'],
      mockMisses: misses,
      textLen: text.length,
      bodyText: text,
    })
    await cdp.shot('01-login')
  }

  // 2) 员工身份下的业务页
  await cdp.evaluate(
    `localStorage.setItem('tea_token','mock.13800000004.1'); localStorage.removeItem('tea_user'); 'ok'`,
  )
  const PAGES = [
    {
      name: '工作台-双模入口',
      path: '/workbench',
      expect: ['新建差旅申请', '槽位明细', '快捷表单', 'AI 对话 Agent', '最近差旅'],
    },
    { name: '我的差旅', path: '/trips', expect: ['我的差旅', 'TR2026'] },
    {
      name: '差旅详情-比价',
      path: '/trips/5002',
      expect: ['供应商比价', '最低价', '部门预算', '确认行程'],
    },
    { name: '差旅详情-超标', path: '/trips/5001', expect: ['超标', '风险'] },
    {
      name: '草稿编辑-双模',
      path: '/drafts/7001',
      expect: ['槽位明细', '出差事由', 'AI 对话 Agent'],
    },
    { name: '我的报销', path: '/expenses/reports', expect: ['我的报销', 'EX2026'] },
    {
      name: '报销单详情',
      path: '/expenses/reports/9001',
      expect: ['缺票', '补充材料', '费用项'],
    },
    { name: '制度问答', path: '/policy-qa', expect: ['制度问答', '引用条款', '自检'] },
    { name: '行程模板', path: '/templates/trip', expect: ['模板'] },
    { name: '404', path: '/not-exist-page', expect: ['页面不存在'] },
  ]

  for (const p of PAGES) {
    await open(cdp, p.path)
    const { text, misses } = await readState(cdp)
    record(p.name, p.path, cdp, { expect: p.expect, mockMisses: misses, textLen: text.length, bodyText: text })
    await cdp.shot(p.name.replace(/[（）\-/]/g, '_'))
  }

  // 管理员视角：审批 + 运维
  await cdp.evaluate(
    `localStorage.setItem('tea_token','mock.13800000001.1'); localStorage.removeItem('tea_user'); 'ok'`,
  )
  for (const p of [
    { name: '审批待办工作台', path: '/approvals', expect: ['待我审批', '批量审批', '摘要'] },
    { name: '运维监控面板', path: '/ops/monitor', expect: ['QPS', '对账', '供应商'] },
  ]) {
    await open(cdp, p.path, 3000)
    const { text, misses } = await readState(cdp)
    record(p.name, p.path, cdp, { expect: p.expect, mockMisses: misses, textLen: text.length, bodyText: text })
    await cdp.shot(p.name.replace(/[（）\-/]/g, '_'))
  }
}

async function checkFlows(cdp) {
  // ---------- Flow 1：真实登录 ----------
  await cdp.evaluate('localStorage.clear(); "ok"')
  await open(cdp, '/login', 1800)
  cdp.consoleErrors.length = 0
  const loginOk = await cdp.evaluate(`(async () => {
    const setVal = (el, v) => {
      const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set
      setter.call(el, v)
      el.dispatchEvent(new Event('input', { bubbles: true }))
      el.dispatchEvent(new Event('change', { bubbles: true }))
    }
    const inputs = document.querySelectorAll('input')
    setVal(inputs[0], '13800000004')
    setVal(inputs[1], '123456')
    await new Promise(r => setTimeout(r, 300))
    const btn = [...document.querySelectorAll('button')].find(b => b.innerText.replace(/\\s/g,'').includes('登录'))
    if (!btn) return 'no-login-button'
    btn.click()
    await new Promise(r => setTimeout(r, 2600))
    return location.pathname
  })()`)
  const f1ok = loginOk === '/workbench'
  flows.push({ name: '手机号+验证码登录', ok: f1ok, detail: `redirect=${loginOk}` })
  console.log(`[${f1ok ? 'PASS' : 'FAIL'}] 登录交互             redirect -> ${loginOk}`)
  await cdp.shot('flow-01-after-login')

  // ---------- Flow 2：双模同源（表单写入 -> 槽位明细） ----------
  cdp.consoleErrors.length = 0
  const formSync = await cdp.evaluate(`(async () => {
    const setVal = (el, v) => {
      const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set
      setter.call(el, v)
      el.dispatchEvent(new Event('input', { bubbles: true }))
      el.dispatchEvent(new Event('change', { bubbles: true }))
    }
    const input = document.querySelector('.form-renderer input')
    if (!input) return { ok: false, reason: 'no-input' }
    setVal(input, 'UI自检-客户现场实施')
    await new Promise(r => setTimeout(r, 1800))
    const inspector = document.querySelector('.dual-inspector')
    return { ok: (inspector?.innerText || '').includes('UI自检-客户现场实施'), excerpt: (inspector?.innerText||'').slice(0,100) }
  })()`)
  flows.push({ name: '表单->槽位同步', ok: !!formSync?.ok, detail: formSync?.excerpt })
  console.log(`[${formSync?.ok ? 'PASS' : 'FAIL'}] 双模表单写槽位        ${formSync?.ok ? 'inspector synced' : 'not synced'}`)
  await cdp.shot('flow-02-form-sync')

  // ---------- Flow 3：AI 对话 SSE（工具调用 + 打字机） ----------
  cdp.consoleErrors.length = 0
  const chat = await cdp.evaluate(`(async () => {
    const labels = [...document.querySelectorAll('.mode-switch label, .mode-switch .arco-radio-button')]
    const chatTab = labels.find(t => (t.innerText || '').includes('AI 对话'))
    if (!chatTab) return { ok: false, reason: 'no-chat-tab' }
    chatTab.click()
    await new Promise(r => setTimeout(r, 700))
    const suggestion = document.querySelector('.suggestion-tag')
    if (!suggestion) return { ok: false, reason: 'no-suggestion' }
    suggestion.click()
    await new Promise(r => setTimeout(r, 9000))
    const body = document.body.innerText
    return { ok: body.includes('工具调用') && body.includes('上海'), tools: body.includes('槽位抽取') && body.includes('多供应商比价'), excerpt: body.slice(-200) }
  })()`)
  flows.push({ name: 'SSE对话(工具+打字机)', ok: !!chat?.ok, detail: chat?.tools ? 'tools shown' : '' })
  console.log(`[${chat?.ok ? 'PASS' : 'FAIL'}] AI 对话 SSE          tools=${chat?.tools ? 'yes' : 'no'} text=${chat?.ok ? 'yes' : 'no'}`)
  await cdp.shot('flow-03-agent-sse')

  // ---------- Flow 4：审批列表 + 摘要抽屉 ----------
  await cdp.evaluate(`localStorage.setItem('tea_token','mock.13800000001.1'); localStorage.removeItem('tea_user'); 'ok'`)
  cdp.consoleErrors.length = 0
  await open(cdp, '/approvals', 3000)
  const approval = await cdp.evaluate(`(async () => {
    const rows = [...document.querySelectorAll('.arco-table-tr')].filter(r => r.querySelector('td'))
    const summaryBtn = [...document.querySelectorAll('button')].find(b => (b.innerText||'').trim() === '摘要')
    if (summaryBtn) { summaryBtn.click(); await new Promise(r => setTimeout(r, 1600)) }
    const drawer = document.querySelector('.arco-drawer')
    return { rows: rows.length, drawerText: (drawer?.innerText || '').slice(0, 120) }
  })()`)
  const f4ok = (approval?.rows || 0) > 0 && (approval?.drawerText || '').length > 20
  flows.push({ name: '审批列表+摘要抽屉', ok: f4ok, detail: `rows=${approval?.rows}` })
  console.log(`[${f4ok ? 'PASS' : 'FAIL'}] 审批待办             rows=${approval?.rows} drawer=${(approval?.drawerText||'').length}字`)
  await cdp.shot('flow-04-approval-drawer')
}

async function main() {
  const target = await newTarget('about:blank')
  const cdp = await connect(target.webSocketDebuggerUrl)
  await cdp.send('Page.enable')
  await cdp.send('Runtime.enable')
  await cdp.send('Log.enable')
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: 1600,
    height: 1000,
    deviceScaleFactor: 1,
    mobile: false,
  })

  // 清掉上次运行的登录态，保证登录页检查有效
  await cdp.send('Page.navigate', { url: BASE + '/login' })
  await sleep(900)
  await cdp.evaluate('localStorage.clear(); "ok"')

  await checkPages(cdp)
  await checkFlows(cdp)

  const failedPages = results.filter((r) => !r.ok)
  const failedFlows = flows.filter((f) => !f.ok)

  console.log('\n================ 汇总 ================')
  console.log(`页面检查：${results.length - failedPages.length}/${results.length} 通过`)
  console.log(`交互链路：${flows.length - failedFlows.length}/${flows.length} 通过`)
  failedPages.forEach((f) =>
    console.log(`  x ${f.name}: ${[...f.errors, ...f.missing, ...f.mockMisses].join(' | ')}`),
  )
  failedFlows.forEach((f) => console.log(`  x ${f.name}: ${f.detail || 'failed'}`))

  writeFileSync(
    join(OUT_DIR, 'e2e-result.json'),
    JSON.stringify({ pages: results, flows, generatedAt: new Date().toISOString() }, null, 2),
    'utf-8',
  )
  console.log(`截图与结果：${OUT_DIR}`)
  process.exit(failedPages.length || failedFlows.length ? 1 : 0)
}

main().catch((e) => {
  console.error('E2E failed:', e)
  process.exit(2)
})