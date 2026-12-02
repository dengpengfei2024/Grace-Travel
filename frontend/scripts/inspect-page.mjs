/**
 * 单页调试脚本：打开指定路由，打印正文 / 控制台错误 / 未实现接口 / 表格行数
 * 用法：node scripts/inspect-page.mjs /approvals [token]
 */
const BASE = process.env.E2E_BASE || 'http://127.0.0.1:5173'
const CDP = process.env.CDP_ENDPOINT || 'http://127.0.0.1:9222'
const path = process.argv[2] || '/workbench'
const token = process.argv[3] || 'mock.13800000001.1'

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

const target = await (await fetch(`${CDP}/json/new?about:blank`, { method: 'PUT' })).json()
const ws = new WebSocket(target.webSocketDebuggerUrl)
await new Promise((res) => ws.addEventListener('open', res, { once: true }))

let id = 0
const pending = new Map()
const errors = []
ws.addEventListener('message', (ev) => {
  const msg = JSON.parse(ev.data)
  if (msg.id && pending.has(msg.id)) {
    const { resolve } = pending.get(msg.id)
    pending.delete(msg.id)
    resolve(msg.result)
    return
  }
  if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
    errors.push('console.error: ' + msg.params.args.map((a) => a.value ?? a.description).join(' '))
  }
  if (msg.method === 'Runtime.exceptionThrown') {
    errors.push('exception: ' + (msg.params.exceptionDetails.exception?.description || ''))
  }
})

function send(method, params = {}) {
  const n = ++id
  return new Promise((resolve) => {
    pending.set(n, { resolve })
    ws.send(JSON.stringify({ id: n, method, params }))
  })
}

async function evaluate(expression) {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
  if (r.exceptionDetails) return 'EVAL_ERROR: ' + (r.exceptionDetails.exception?.description || '')
  return r.result?.value
}

await send('Page.enable')
await send('Runtime.enable')
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false })

// 先写入 token
await send('Page.navigate', { url: `${BASE}/login` })
await sleep(1200)
await evaluate(`localStorage.setItem('tea_token','${token}'); localStorage.removeItem('tea_user'); 'ok'`)

await send('Page.navigate', { url: BASE + path })
await sleep(Number(process.env.WAIT || 4000))

const info = await evaluate(`({
  path: location.pathname,
  text: (document.body.innerText || '').slice(0, 2000),
  rows: document.querySelectorAll('.arco-table-tbody .arco-table-tr').length,
  tables: document.querySelectorAll('.arco-table').length,
  empty: !!document.querySelector('.arco-empty'),
  spin: document.querySelectorAll('.arco-spin-loading').length,
  messages: [...document.querySelectorAll('.arco-message-content')].map(e => e.innerText),
  misses: window.__MOCK_MISSES__ || [],
  drawer: !!document.querySelector('.arco-drawer')
})`)
console.log(JSON.stringify(info, null, 2))
if (errors.length) {
  console.log('\n控制台错误：')
  errors.forEach((e) => console.log(' · ' + e))
}
process.exit(0)