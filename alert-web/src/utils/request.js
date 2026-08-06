import axios from 'axios'
import { ElMessage } from 'element-plus'

const request = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || '/api/v1',
  timeout: 15000
})

request.interceptors.request.use(config => {
  const token = localStorage.getItem('sec_token')
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

request.interceptors.response.use(
  response => {
    if (response.config.responseType === 'blob') return response
    const result = response.data
    if (result.code !== 200) {
      if (!response.config.silent) ElMessage.error(result.message || '请求失败')
      return Promise.reject(new Error(result.message))
    }
    return result.data
  },
  error => {
    if (error.response?.status === 401) {
      localStorage.removeItem('sec_token')
      location.href = '/login'
    }
    if (!error.config?.silent) ElMessage.error(error.response?.data?.message || error.message || '网络异常')
    return Promise.reject(error)
  }
)

export default request
