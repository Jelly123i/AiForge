import request from '../utils/request'

export const getSkills = params => request.get('/apimgr/skills', { params })
export const getSkill = id => request.get(`/apimgr/skills/${id}`)
export const generateSkillFromDebug = (executionId, data) => request.post(`/apimgr/skills/from-debug/${executionId}`, data)
export const generateSkillFromAutomation = (runId, data) => request.post(`/apimgr/skills/from-automation/${runId}`, data)
export const downloadSkill = id => request.get(`/apimgr/skills/${id}/download`, { responseType: 'blob' })
export const deleteSkill = id => request.delete(`/apimgr/skills/${id}`)
