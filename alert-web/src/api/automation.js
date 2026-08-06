import request from '../utils/request'

export const getAutomationScenarios = params => request.get('/apimgr/automation/scenarios', { params })
export const getAutomationScenario = id => request.get(`/apimgr/automation/scenarios/${id}`)
export const createAutomationScenario = data => request.post('/apimgr/automation/scenarios', data)
export const updateAutomationScenario = (id, data) => request.put(`/apimgr/automation/scenarios/${id}`, data)
export const deleteAutomationScenario = id => request.delete(`/apimgr/automation/scenarios/${id}`)
export const runAutomationScenario = id => request.post(`/apimgr/automation/scenarios/${id}/runs`)
export const getAutomationRuns = params => request.get('/apimgr/automation/runs', { params })
export const getAutomationRun = id => request.get(`/apimgr/automation/runs/${id}`)
export const getAutomationStatistics = () => request.get('/apimgr/automation/statistics')
