import request from '/src/utils/axios/request.js'
import { createDeletionBatcher } from '/src/utils/businessDeletionBatch.js'

export const deletionCapability = createDeletionBatcher(async records => (await request({ url: '/business/records/deletion-capabilities', method: 'post', data: records })).data)
export const deletionPreview = (kind, id) => request({ url: `/business/records/${encodeURIComponent(kind)}/${id}/deletion-preview`, method: 'get' })
export const deleteBusinessRecord = (kind, id, plan) => request({ url: `/business/records/${encodeURIComponent(kind)}/${id}/remove`, method: 'post', data: { version: plan.version, mode: plan.mode } })
