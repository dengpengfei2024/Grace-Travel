/* =====================================================================
 * Mock 内存数据库
 * - 每个业务域的种子数据放在 src/mock/seed/<domain>.js，默认导出工厂函数
 * - 工厂函数保证每次 reset 都拿到干净数据（刷新页面 = 重置演示状态）
 * ===================================================================== */

const seedModules = import.meta.glob('./seed/*.js', { eager: true })

const factories = Object.keys(seedModules)
  .sort()
  .map((k) => seedModules[k].default)
  .filter((f) => typeof f === 'function')

/** 全局可变的 mock 数据仓库 */
export const db = {}

/** 重置为初始种子数据 */
export function resetDb() {
  Object.keys(db).forEach((k) => delete db[k])
  factories.forEach((factory) => {
    try {
      Object.assign(db, factory())
    } catch (e) {
      // eslint-disable-next-line no-console
      console.error('[mock] seed 初始化失败', e)
    }
  })
  // 自增 ID 计数器（起点必须大于各业务域种子里的最大 ID，避免新建数据覆盖演示数据）
  db.__seq = { trip: 5100, draft: 7100, report: 9100, opinion: 4100, booking: 6100, session: 101 }
  // 挂到 window 方便 helpers.currentUser 解析 mock token（仅开发环境）
  if (typeof window !== 'undefined') window.__MOCK_DB__ = db
  return db
}

/** 生成递增 ID */
export function nextId(kind) {
  db.__seq = db.__seq || {}
  db.__seq[kind] = (db.__seq[kind] || 1) + 1
  return db.__seq[kind]
}

resetDb()

export default db