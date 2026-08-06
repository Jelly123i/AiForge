import request from '../utils/request'
export const getApis = params => request.get('/apimgr/interface', { params })
export const createApi = data => request.post('/apimgr/interface', data)
export const importApis = data => request.post('/apimgr/interface/import', data, { timeout: 120000 })
export const updateApi = (id, data) => request.put(`/apimgr/interface/${id}`, data)
export const deleteApi = id => request.delete(`/apimgr/interface/${id}`)
export const toggleApi = (id, status) => request.put(`/apimgr/interface/${id}/status`, { status })
export const testApi = id => request.post(`/apimgr/interface/test/${id}`)
export const callApi = (id, data = {}) => request.post(`/apimgr/interface/call/${id}`, data, { timeout: 130000 })
export const getApiLogs = params => request.get('/apimgr/log/list', { params })
export const getApiEnvironments = applicationId => request.get('/apimgr/environment', { params: { applicationId } })
export const createApiEnvironment = data => request.post('/apimgr/environment', data)
export const updateApiEnvironment = (id, data) => request.put(`/apimgr/environment/${id}`, data)
export const deleteApiEnvironment = id => request.delete(`/apimgr/environment/${id}`)
export const parseApiDocument = (file, metadata = {}) => {
  const data = new FormData()
  data.append('file', file)
  Object.entries(metadata).forEach(([key, value]) => value && data.append(key, value))
  return request.post('/apimgr/interface/document/parse', data, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 1800000
  })
}
export const getApiDocumentParseProgress = jobId =>
  request.get(`/apimgr/interface/document/progress/${jobId}`, { timeout: 10000 })
export const connectDebugWebSocket = data =>
  request.post('/apimgr/debug/websocket/connect', data, { timeout: 15000 })
export const sendDebugWebSocket = (sessionId, data) =>
  request.post(`/apimgr/debug/websocket/${sessionId}/send`, data, { timeout: 15000 })
export const getDebugWebSocketMessages = (sessionId, after = 0) =>
  request.get(`/apimgr/debug/websocket/${sessionId}/messages`, { params: { after }, timeout: 10000 })
export const closeDebugWebSocket = sessionId =>
  request.delete(`/apimgr/debug/websocket/${sessionId}`)
export const invokeDebugGrpc = data =>
  request.post('/apimgr/debug/grpc/invoke', data, { timeout: 130000 })
