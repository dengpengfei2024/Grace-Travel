import { http } from '@/api/request'

/* =====================================================================
 * 双模入口与草稿（对应后端 DraftController，前缀 /api/v1/employee）
 * 说明：槽位（slot）元素固定为 { value, source, confidence, updatedAt }
 *       source ∈ SYSTEM / TEMPLATE / FORM / CHAT
 * ===================================================================== */

/** 表单定义（快捷表单分步 schema） */
export function getFormSchema(scene = 'TRIP_APPLY') {
  return http.get(`/employee/forms/${scene}`)
}

/**
 * 创建草稿（双模同源入口）
 * @param {{scene?:string, mode?:'FORM'|'CHAT', templateId?:number, tripId?:number}} body
 */
export function createDraft(body = {}) {
  return http.post('/employee/drafts', { scene: 'TRIP_APPLY', mode: 'FORM', ...body })
}

/** 草稿详情（槽位态） */
export function getDraft(draftId) {
  return http.get(`/employee/drafts/${draftId}`)
}

/**
 * 逐字段写入槽位（CAS：expectedVersion 不匹配返回 30023）
 * @param {{expectedVersion:number, slots:Array<{key:string,value:any}>, removeKeys?:string[]}} body
 */
export function patchSlots(draftId, body) {
  return http.patch(`/employee/drafts/${draftId}/slots`, body)
}

/**
 * 自然语言抽取槽位（带置信度）
 * @param {{text:string, mergeStrategy?:'FILL_ONLY'|'OVERWRITE_CONFIRMED'}} body
 */
export function extractSlots(draftId, body) {
  return http.post(`/employee/drafts/${draftId}/extract`, { mergeStrategy: 'FILL_ONLY', ...body })
}

/**
 * 提交为差旅/报销单（幂等）
 * @param {{expectedVersion?:number, target?:'TRIP'|'EXPENSE', confirmLowConfidence?:boolean}} body
 */
export function commitDraft(draftId, body = {}) {
  return http.post(`/employee/drafts/${draftId}/commit`, { target: 'TRIP', ...body })
}

/** 丢弃草稿 */
export function discardDraft(draftId) {
  return http.del(`/employee/drafts/${draftId}`)
}