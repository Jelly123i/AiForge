import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

const read = relativePath => readFileSync(new URL(relativePath, import.meta.url), 'utf8')

describe('AiForge branding', () => {
  it('uses the approved product name in every runtime entry point', () => {
    const runtimeCopy = [
      read('./views/LoginView.vue'),
      read('./views/layout/PlatformLayout.vue'),
      read('./router/index.js'),
      read('../index.html'),
      read('../../security-alert-platform/src/main/java/com/sec/alert/core/config/OpenApiConfig.java'),
      read('../../security-alert-platform/pom.xml')
    ].join('\n')

    expect(runtimeCopy).toContain('AiForge')
    expect(runtimeCopy).toContain('安擎能力锻造平台')
    expect(runtimeCopy).not.toMatch(/安擎API管控平台|AEGIS API CONTROL PLATFORM|API ADAPTATION PLATFORM|统一安全告警平台|统一安全告警采集与 API 管理平台/)
  })
})
