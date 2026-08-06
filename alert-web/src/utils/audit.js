const STORAGE_KEY = 'sec_operation_logs'

export const getOperationLogs = () => JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]')

export const addOperationLog = ({ module, feature, action, type = 'OPERATION', operator = '系统管理员', ip = '本机' }) => {
  const logs = getOperationLogs()
  logs.unshift({
    time: new Date().toLocaleString('zh-CN', { hour12: false }),
    operator,
    module,
    feature,
    action,
    type,
    ip
  })
  localStorage.setItem(STORAGE_KEY, JSON.stringify(logs.slice(0, 500)))
}
