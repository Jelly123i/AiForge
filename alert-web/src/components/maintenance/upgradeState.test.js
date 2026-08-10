import assert from 'node:assert/strict'
import test from 'node:test'
import {
  getCompatibilityState,
  getOnlineUpgradeState,
  getRequestFailureState,
  isPreflightExecutionAllowed
} from './upgradeState.js'

test('VERIFIED package metadata remains pending until production preflight passes', () => {
  assert.deepEqual(getCompatibilityState({ status: 'VERIFIED' }), { label: '待预检', type: 'info' })
  assert.equal(isPreflightExecutionAllowed({
    result: { passed: true },
    checks: [{ status: 'PASS' }]
  }), true)
  assert.equal(isPreflightExecutionAllowed({
    result: null,
    checks: [{ status: 'PASS' }]
  }), false)
})

test('timeout and cancellation produce readable feedback and stop polling', () => {
  assert.deepEqual(getRequestFailureState({ code: 'ECONNABORTED' }), {
    message: '升级状态请求超时，已停止自动轮询，请手动刷新后重试。',
    stopPolling: true
  })
  assert.deepEqual(getRequestFailureState({ code: 'ERR_CANCELED' }), {
    message: '升级状态请求已取消，已停止自动轮询。',
    stopPolling: true
  })
})

test('disabled online upgrade explains signed offline release mode', () => {
  assert.deepEqual(getOnlineUpgradeState({ onlineUpgradeEnabled: false }), {
    disabled: true,
    message: '在线升级已禁用；当前仅支持已签名的离线发布包模式。'
  })
  assert.deepEqual(getOnlineUpgradeState({ onlineUpgradeEnabled: true }), {
    disabled: false,
    message: ''
  })
})
