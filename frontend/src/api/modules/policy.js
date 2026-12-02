import { http } from '@/api/request'

/* =====================================================================
 * 制度 / 政策域接口（对应后端 module/policy · PolicyController）
 * 约定：url 不含 /api/v1（由 request.js 的 baseURL 统一拼接），返回已解包的 data
 * 契约：docs/API-CONTRACT-FRONTEND.md §3.10
 * ===================================================================== */

/**
 * 合规预检：提交费用项，由 Policy-as-Code 引擎给出确定性判定
 * 判定结果 result ∈ PASS / OVER_LIMIT / NEED_APPROVAL / FORBIDDEN
 * 注意：真实后端限流 30 次/分钟（超限 code=30026），页面需做好防重复提交
 * @param {object} data 请求体
 * @param {string} [data.tripType] DOMESTIC / INTERNATIONAL，默认 DOMESTIC
 * @param {string} [data.cityLevel] TIER_1 / TIER_2 / OTHER / INTL，默认 TIER_1
 * @param {Array<{category:string,amount:string|number,currency?:string,date?:string}>} data.items 费用项
 * @param {number} [data.employeeId] 缺省为当前登录人
 * @param {object} [opt] request 选项，如 { silent: true } 关闭全局错误提示
 * @returns {Promise<{result:string,totalAmount:string,allowedAmount:string,currency:string,
 *   violations:Array<object>,citations:Array<object>,ruleVersion:number,employeeId:number}>}
 */
export function checkPolicy(data, opt = {}) {
  return http.post('/policies/check', data, opt)
}

/**
 * 制度解释（RAG）：输入自然语言问题，返回答案 + 命中的制度条款引用
 * 回答只依据已发布制度条款，未命中时 degraded=true（规则兜底话术）
 * @param {object} data 请求体
 * @param {string} data.question 用户问题
 * @param {{cityLevel?:string,amount?:string|number}} [data.context] 上下文（城市等级/申报金额）
 * @param {string} [data.category] 可选：限定费用类别 AIRFARE/HOTEL/MEAL/TRANSPORT
 * @param {number[]} [data.clauseIds] 可选：只检索指定条款
 * @param {object} [opt] request 选项
 * @returns {Promise<{answer:string,citations:Array<{clauseId:number,docId:number,
 *   versionNo:number,page:number,paragraph:number,text:string}>,confidence:number,degraded:boolean}>}
 */
export function explainPolicy(data, opt = {}) {
  return http.post('/policies/explain', data, opt)
}

/**
 * 制度文件列表（管理端只读，标准 PageResult）
 * @param {{page?:number,size?:number}} [params]
 * @param {object} [opt] request 选项
 * @returns {Promise<{list:Array<object>,total:number,page:number,size:number}>}
 *   元素：{docId,title,fileName,fileUrl,status,currentVersion,clauseCount,effectiveFrom,scope,createdAt}
 */
export function listPolicyDocuments(params = {}, opt = {}) {
  return http.get('/admin/policies/documents', params, opt)
}

/**
 * 规则列表（管理端只读）：返回带 DSL 的条款视图，制度速查卡与规则引擎共用
 * @param {{version?:number,code?:string,enabled?:boolean}} [params]
 * @param {object} [opt] request 选项
 * @returns {Promise<{list:Array<object>,total:number}>}
 *   clauseView：{clauseId,seq,text,category,sourceRef,confidence,ruleDsl,ruleCode,needsReview,enabled,versionNo}
 */
export function listPolicyRules(params = {}, opt = {}) {
  return http.get('/admin/policies/rules', params, opt)
}

/**
 * 规则版本列表（管理端只读）
 * @param {object} [params] 预留查询参数
 * @param {object} [opt] request 选项
 * @returns {Promise<{list:Array<{docId:number,title:string,versionNo:number,ruleCount:number,
 *   status:string,current:boolean,publishedAt:string}>}>}
 */
export function listPolicyVersions(params = {}, opt = {}) {
  return http.get('/admin/policies/versions', params, opt)
}