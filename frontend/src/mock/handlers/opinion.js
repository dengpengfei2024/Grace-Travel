/* =====================================================================
 * 意见域 Mock 接口（对应后端 OpinionController / OpinionService）
 * 路径不含 /api/v1 前缀，由 mock 引擎统一分发
 * 覆盖：意见创建 / 列表 / 回复链 / 更新 / 删除 / 已读 / 未读数 / 意见模板
 * 说明：可见性过滤逻辑与后端 OpinionService.canSee 对齐
 *   PUBLIC        全员可见
 *   APPROVER_ONLY 审批人 / 财务 / 租户管理员可见（EMPLOYEE 不可见）
 *   FINANCE_ONLY  仅财务 / 租户管理员可见
 *   PRIVATE       仅作者（与后端一致：管理员也可见）
 * ===================================================================== */
import { MockError, clone } from '../helpers'
import { nextId } from '../db'
import { isoTime } from '../seed/approval'

/** 可见性收窄顺序：回复只能继承或收窄，不能放宽 */
const VISIBILITIES = ['PUBLIC', 'APPROVER_ONLY', 'FINANCE_ONLY', 'PRIVATE']

/* ---------------------------------------------------------------------
 * 通用工具（同时导出给 approval handler 复用，避免重复实现）
 * ------------------------------------------------------------------- */

/** 当前登录人能否看到某条意见 */
export function canSeeOpinion(opinion, user) {
  if (!user || !opinion) return false
  if (opinion.authorId === user.id) return true
  if (user.role === 'TENANT_ADMIN') return true
  const visibility = opinion.visibility || 'PUBLIC'
  if (visibility === 'PUBLIC') return true
  if (visibility === 'APPROVER_ONLY') return user.role === 'APPROVER' || user.role === 'FINANCE'
  if (visibility === 'FINANCE_ONLY') return user.role === 'FINANCE'
  return false // PRIVATE：只有作者与管理员
}

/** 已读标记的存储键 */
function readKey(userId, opinionId) {
  return `${userId}:${opinionId}`
}

/** 是否已读（作者对自己意见恒为已读） */
export function isOpinionRead(db, userId, opinion) {
  if (opinion.authorId === userId) return true
  return Boolean((db.opinionReads || {})[readKey(userId, opinion.opinionId)])
}

/** 意见视图：与后端 OpinionService.view 字段一致（mentions 只给 userId 数组） */
export function opinionView(opinion, user, db) {
  const parent = opinion.parentId
    ? (db.opinions || []).find((o) => o.opinionId === opinion.parentId)
    : null
  return {
    opinionId: opinion.opinionId,
    bizType: opinion.bizType,
    bizId: opinion.bizId,
    node: opinion.node || null,
    authorId: opinion.authorId,
    authorName: opinion.authorName,
    authorRole: opinion.authorRole,
    action: opinion.action || 'COMMENT',
    content: opinion.content,
    visibility: opinion.visibility || 'PUBLIC',
    parentId: opinion.parentId ?? null,
    rootId: opinion.rootId ?? null,
    depth: opinion.depth || 0,
    attachments: clone(opinion.attachments || []),
    mentions: clone(opinion.mentions || []),
    templateId: opinion.templateId ?? null,
    readByMe: isOpinionRead(db, user.id, opinion),
    parentDeleted: Boolean(parent && parent.deletedAt),
    revision: opinion.revision || 1,
    createdAt: opinion.createdAt,
    updatedAt: opinion.updatedAt || opinion.createdAt,
  }
}

/** 某个业务单据下"当前用户可见"的意见（按创建时间升序） */
export function listVisibleOpinions(db, user, bizType, bizId) {
  return (db.opinions || [])
    .filter((o) => !o.deletedAt)
    .filter((o) => (bizType ? o.bizType === bizType : true))
    .filter((o) => (bizId === undefined || bizId === null || bizId === '' ? true : String(o.bizId) === String(bizId)))
    .filter((o) => canSeeOpinion(o, user))
    .sort((a, b) => new Date(a.createdAt) - new Date(b.createdAt))
}

/** 路径取值：兼容 compliance.actual / docs[0].title 写法，供模板变量替换 */
function getByPath(ctx, path) {
  if (!ctx || !path) return undefined
  return String(path)
    .split('.')
    .reduce((cur, part) => {
      if (cur === null || cur === undefined) return undefined
      const match = part.match(/^([^[\]]+)(?:\[(\d+)])?$/)
      if (!match) return undefined
      const value = cur[match[1]]
      if (match[2] === undefined) return value
      return Array.isArray(value) ? value[Number(match[2])] : undefined
    }, ctx)
}

/** 意见模板渲染：只做 {{path}} 变量替换，不执行表达式（与后端一致） */
export function renderTemplateContent(content, ctx) {
  return String(content || '').replace(/\{\{\s*([^{}]+?)\s*\}\}/g, (all, path) => {
    const value = getByPath(ctx, path)
    return value === undefined || value === null ? '' : String(value)
  })
}

/**
 * 写入一条意见（供本文件 POST /opinions 与 approval handler 的审批动作复用）
 * @returns {object} 意见原始记录
 */
export function createOpinionRecord(db, user, payload = {}) {
  const bizType = payload.bizType || 'TRIP'
  const bizId = payload.bizId
  if (bizId === undefined || bizId === null || bizId === '') {
    throw new MockError(20001, '参数校验失败：bizId 不能为空')
  }

  let content = payload.content === undefined || payload.content === null ? null : String(payload.content)
  const action = String(payload.action || 'COMMENT').toUpperCase()

  // 与后端一致：驳回/退回/转交/加签/挂起必须写意见（≥5 字）
  const opinionRequired = ['REJECT', 'RETURN', 'TRANSFER', 'ADD_SIGN', 'HOLD'].includes(action)
  if (opinionRequired && (!content || content.trim().length < 5)) {
    throw new MockError(20001, '驳回/退回/转交/加签/挂起必须填写意见（≥5 字）')
  }
  if (content !== null && content.length > 1000) {
    throw new MockError(20001, '意见正文不超过 1000 字')
  }

  // 传模板且正文为空时，用模板渲染（缺少变量按空串处理，预览接口才严格校验）
  if ((content === null || content === '') && payload.templateId) {
    const template = (db.opinionTemplates || []).find((t) => t.templateId === Number(payload.templateId))
    if (!template) throw new MockError(20001, '意见模板不存在')
    content = renderTemplateContent(template.content, payload.context || {})
  }

  // 父意见与深度：depth = min(2, parent.depth + 1)，超过 2 层由前端折叠展示
  const parentId = payload.parentId === undefined || payload.parentId === null || payload.parentId === ''
    ? null
    : Number(payload.parentId)
  let parent = null
  if (parentId !== null) {
    parent = (db.opinions || []).find((o) => o.opinionId === parentId && !o.deletedAt)
    if (!parent) throw new MockError(30014, '意见不存在或已删除')
  }

  const visibility = payload.visibility || (parent ? parent.visibility : 'PUBLIC')
  if (!VISIBILITIES.includes(visibility)) {
    throw new MockError(20001, `visibility 非法：${visibility}`)
  }
  // 回复可见性只能继承或收窄
  if (parent && VISIBILITIES.indexOf(visibility) < VISIBILITIES.indexOf(parent.visibility || 'PUBLIC')) {
    throw new MockError(30015, '回复不能放宽可见性（只能继承或收窄）')
  }

  const nowIso = isoTime()
  const record = {
    opinionId: nextId('opinion'),
    bizType,
    bizId: Number(bizId),
    node: payload.node || null,
    authorId: user.id,
    authorName: user.name,
    authorRole: user.role,
    action,
    content: content === null || content === '' ? null : content,
    visibility,
    parentId,
    rootId: parent ? (parent.rootId || parent.opinionId) : null,
    depth: parent ? Math.min(2, (parent.depth || 0) + 1) : 0,
    attachments: clone(payload.attachments || []),
    mentions: clone(payload.mentionUserIds || payload.mentions || []),
    templateId: payload.templateId ? Number(payload.templateId) : null,
    revision: 1,
    createdAt: nowIso,
    updatedAt: nowIso,
    deletedAt: null,
  }
  db.opinions = db.opinions || []
  db.opinions.push(record)
  // 自己发的意见默认已读
  db.opinionReads = db.opinionReads || {}
  db.opinionReads[readKey(user.id, record.opinionId)] = true
  return record
}

/** 模板视图（与后端 templateView 字段一致） */
function templateView(template) {
  return {
    templateId: template.templateId,
    scene: template.scene,
    roleScope: template.roleScope,
    category: template.category,
    title: template.title,
    content: template.content,
    variables: clone(template.variables || []),
    defaultAction: template.defaultAction,
    defaultVisibility: template.defaultVisibility,
    notifyPolicy: template.notifyPolicy,
    enabled: template.enabled,
    revision: template.revision,
    usageCount: template.usageCount,
  }
}

/* ---------------------------------------------------------------------
 * 路由表
 * ------------------------------------------------------------------- */
export const routes = [
  /* 创建意见 / 回复（parentId 指向已有意见即为回复） */
  {
    method: 'POST',
    path: '/opinions',
    handler({ body, db, user }) {
      const record = createOpinionRecord(db, user, body || {})
      return {
        opinionId: record.opinionId,
        rootId: record.rootId || record.opinionId,
        depth: record.depth,
        visibility: record.visibility,
        createdAt: record.createdAt,
      }
    },
  },

  /* 意见列表：直接返回数组（契约明确不是 PageResult），已按可见性过滤 */
  {
    method: 'GET',
    path: '/opinions',
    handler({ query, db, user }) {
      const page = Math.max(Number(query.page || 1), 1)
      const size = Math.min(Math.max(Number(query.size || 20), 1), 100)
      let list = listVisibleOpinions(db, user, query.bizType || null, query.bizId)
      if (query.visibility) list = list.filter((o) => o.visibility === query.visibility)
      return list.slice((page - 1) * size, (page - 1) * size + size).map((o) => opinionView(o, user, db))
    },
  },

  /* 未读数（放在 /opinions/:id/thread 之前不影响匹配：路径段数不同） */
  {
    method: 'GET',
    path: '/opinions/unread-count',
    handler({ query, db, user }) {
      const scope = listVisibleOpinions(db, user, query.bizType || null, query.bizId)
      const unread = scope.filter((o) => o.authorId !== user.id && !isOpinionRead(db, user.id, o)).length
      return { unread }
    },
  },

  /* 回复链：入参可以是链上任意节点，统一解析到 rootId；depth>=2 的回复标记 folded */
  {
    method: 'GET',
    path: '/opinions/:id/thread',
    handler({ params, db, user }) {
      const id = Number(params.id)
      const target = (db.opinions || []).find((o) => o.opinionId === id && !o.deletedAt)
      if (!target) throw new MockError(30014, '意见不存在或已删除')
      if (!canSeeOpinion(target, user)) throw new MockError(30015, '无权查看该意见')

      const rootId = target.rootId || target.opinionId
      const chain = (db.opinions || [])
        .filter((o) => !o.deletedAt && (o.opinionId === rootId || o.rootId === rootId))
        .sort((a, b) => new Date(a.createdAt) - new Date(b.createdAt))
      const visible = chain.filter((o) => canSeeOpinion(o, user))

      // depth>=2 的回复折叠到第 2 层：找到它所属的 depth===1 祖先
      const levelOneOf = (opinion) => {
        let cur = opinion
        while (cur && cur.parentId) {
          const parent = chain.find((o) => o.opinionId === cur.parentId)
          if (!parent) return null
          if ((parent.depth || 0) === 1) return parent
          cur = parent
        }
        return null
      }

      const items = visible.map((opinion) => {
        const view = opinionView(opinion, user, db)
        if ((opinion.depth || 0) >= 2) {
          const anchor = levelOneOf(opinion)
          return { ...view, folded: true, foldedParentId: anchor ? anchor.opinionId : null }
        }
        return { ...view, folded: false, foldedParentId: null }
      })

      return {
        rootId,
        total: chain.length,
        hiddenCount: chain.length - visible.length,
        foldedCount: items.filter((i) => i.folded).length,
        items,
      }
    },
  },

  /* 更新意见：仅作者、且 15 分钟内 */
  {
    method: 'PUT',
    path: '/opinions/:id',
    handler({ params, body, db, user }) {
      const opinion = (db.opinions || []).find((o) => o.opinionId === Number(params.id) && !o.deletedAt)
      if (!opinion) throw new MockError(30014, '意见不存在或已删除')
      if (opinion.authorId !== user.id) throw new MockError(10003, '只能编辑自己的意见')
      if (Date.now() - new Date(opinion.createdAt).getTime() > 15 * 60 * 1000) {
        throw new MockError(30007, '超过 15 分钟不可编辑')
      }
      const content = body && body.content === undefined ? '' : String(body.content || '')
      if (!content.trim()) throw new MockError(20001, '内容不能为空')
      if (content.length > 1000) throw new MockError(20001, '意见正文不超过 1000 字')
      opinion.content = content
      opinion.revision = (opinion.revision || 1) + 1
      opinion.updatedAt = isoTime()
      return opinionView(opinion, user, db)
    },
  },

  /* 删除意见：作者 15 分钟内或管理员，软删（前端显示"原评论已删除"） */
  {
    method: 'DELETE',
    path: '/opinions/:id',
    handler({ params, db, user }) {
      const opinion = (db.opinions || []).find((o) => o.opinionId === Number(params.id) && !o.deletedAt)
      if (!opinion) throw new MockError(30014, '意见不存在或已删除')
      const mineWithin15 = opinion.authorId === user.id && Date.now() - new Date(opinion.createdAt).getTime() <= 15 * 60 * 1000
      if (!mineWithin15 && user.role !== 'TENANT_ADMIN') {
        throw new MockError(10003, '仅作者 15 分钟内或管理员可删除')
      }
      opinion.deletedAt = isoTime()
      return null
    },
  },

  /* 标记已读 */
  {
    method: 'POST',
    path: '/opinions/:id/read',
    handler({ params, db, user }) {
      const opinion = (db.opinions || []).find((o) => o.opinionId === Number(params.id) && !o.deletedAt)
      if (!opinion) throw new MockError(30014, '意见不存在或已删除')
      if (!canSeeOpinion(opinion, user)) throw new MockError(30015, '无权查看该意见')
      db.opinionReads = db.opinionReads || {}
      db.opinionReads[readKey(user.id, opinion.opinionId)] = true
      return null
    },
  },

  /* 意见模板列表（管理端接口，审批页复用做快捷语） */
  {
    method: 'GET',
    path: '/admin/opinion-templates',
    handler({ query, db }) {
      let list = clone(db.opinionTemplates || [])
      if (query.scene) list = list.filter((t) => t.scene === query.scene)
      if (query.category) list = list.filter((t) => t.category === query.category)
      if (query.enabled !== undefined && query.enabled !== '') {
        const enabled = String(query.enabled) === 'true'
        list = list.filter((t) => Boolean(t.enabled) === enabled)
      }
      return list.map(templateView)
    },
  },

  /* 模板预览：必填变量缺失时抛 30018（与后端一致） */
  {
    method: 'POST',
    path: '/admin/opinion-templates/:id/preview',
    handler({ params, body, db }) {
      const template = (db.opinionTemplates || []).find((t) => t.templateId === Number(params.id))
      if (!template) throw new MockError(20001, '意见模板不存在')
      const context = (body && body.context) || {}
      const missing = (template.variables || [])
        .filter((v) => v.required)
        .map((v) => v.key)
        .filter((key) => {
          const variable = (template.variables || []).find((v) => v.key === key)
          return getByPath(context, variable.path) === undefined
        })
      if (missing.length > 0) throw new MockError(30018, `缺少模板变量：${missing.join(',')}`)
      return { content: renderTemplateContent(template.content, context), missingVariables: [] }
    },
  },
]

export default routes