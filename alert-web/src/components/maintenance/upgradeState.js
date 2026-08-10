const PASSING_CHECKS = new Set(['PASS', 'PASSED', 'OK', 'SUCCESS', 'SUCCEEDED', 'VERIFIED'])
const WARNING_CHECKS = new Set(['WARN', 'WARNING'])
const FAILING_CHECKS = new Set(['FAIL', 'FAILED', 'ERROR', 'BLOCKED'])

function checkStatus(check) {
  if (check?.passed === true) return 'PASS'
  if (check?.passed === false) return 'FAIL'
  const value = String(check?.status || check?.result || '').toUpperCase()
  if (PASSING_CHECKS.has(value)) return 'PASS'
  if (WARNING_CHECKS.has(value)) return 'WARN'
  return FAILING_CHECKS.has(value) ? 'FAIL' : 'WARN'
}

export function isPreflightExecutionAllowed({ loading, error, result, checks = [] }) {
  if (loading || error || !result) return false
  if (result.passed === false || result.success === false || result.ready === false) return false
  if (checks.some(check => checkStatus(check) === 'FAIL')) return false
  if (result.passed === true || result.success === true || result.ready === true) return true
  return checks.length > 0 && checks.every(check => ['PASS', 'WARN'].includes(checkStatus(check)))
}

export function getCompatibilityState(metadata) {
  const compatible = metadata?.compatible ?? metadata?.compatibility?.compatible
  const status = String(metadata?.compatibilityStatus || metadata?.compatibility?.status || '').toUpperCase()
  if (compatible === false || ['INCOMPATIBLE', 'FAIL', 'FAILED'].includes(status)) return { label: '不兼容', type: 'danger' }
  if (compatible === true || ['COMPATIBLE', 'PASS', 'PASSED'].includes(status)) return { label: '兼容', type: 'success' }
  return { label: '待预检', type: 'info' }
}

export function getRequestFailureState(error, operation = '升级状态请求') {
  if (['ERR_CANCELED'].includes(error?.code) || ['CanceledError', 'AbortError'].includes(error?.name)) {
    return { message: `${operation}已取消，已停止自动轮询。`, stopPolling: true }
  }
  if (['ECONNABORTED', 'ETIMEDOUT'].includes(error?.code)) {
    return { message: `${operation}超时，已停止自动轮询，请手动刷新后重试。`, stopPolling: true }
  }
  return null
}

export function getOnlineUpgradeState(capabilities) {
  const disabled = capabilities?.onlineUpgradeEnabled === false
  return disabled
    ? { disabled: true, message: '在线升级已禁用；当前仅支持已签名的离线发布包模式。' }
    : { disabled: false, message: '' }
}
