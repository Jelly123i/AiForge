import request from '../utils/request'
export const getDashboard = () => request.get('/alert/dashboard/summary')
export const getAlerts = params => request.get('/alert/list', { params })
export const getAlert = id => request.get(`/alert/${id}`)
export const collectAlerts = (apiId, params = {}) => request.post(`/alert/collect/${apiId}`, params)
export const createAlertExport = criteria => request.post('/alert/export', criteria)
export const getAlertExport = jobId => request.get(`/alert/export/${jobId}`)
