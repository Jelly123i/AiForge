import request from '../utils/request'

export const getApplications = params => request.get('/resources/applications', { params })
export const getApplication = id => request.get(`/resources/applications/${id}`)
export const createApplication = data => request.post('/resources/applications', data)
export const updateApplication = (id, data) => request.put(`/resources/applications/${id}`, data)
export const deleteApplication = id => request.delete(`/resources/applications/${id}`)
