<template>
  <div class="debug-page">
    <section class="studio-shell">
      <aside class="api-browser">
        <div class="browser-title">
          <div><strong>平台接口</strong><small>PLATFORM APIS</small></div>
          <el-button link :loading="apiLoading" @click="reloadApis"><el-icon><Refresh /></el-icon></el-button>
        </div>
        <nav class="protocol-tabs"><button v-for="item in debugProtocols" :key="item.value" :class="{active:debugProtocol===item.value}" @click="switchDebugProtocol(item.value)">{{ item.label }}</button></nav>
        <template v-if="debugProtocol==='HTTP'">
          <el-input v-model="apiKeyword" clearable placeholder="搜索接口">
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
          <div class="api-filter"><button :class="{active:statusFilter==='ALL'}" @click="statusFilter='ALL'">全部</button><button :class="{active:statusFilter==='ENABLED'}" @click="statusFilter='ENABLED'">已启用</button></div>
          <div v-loading="apiLoading" class="api-items">
            <button v-for="api in filteredApis" :key="api.id" :class="{active:selectedApi?.id===api.id,disabled:api.status!==1}" @click="handleSelectApi(api)">
              <span :class="['method-label',api.requestMethod]">{{ api.requestMethod }}</span>
              <p><strong>{{ api.apiName }}</strong><small>{{ api.requestUrl }}</small></p>
              <i v-if="selectedApi?.id===api.id&&requestDirty" class="unsaved-indicator" title="配置已修改，尚未保存"></i>
            </button>
            <LuxEmpty v-if="!apiLoading&&!filteredApis.length" title="暂无平台接口" description="请先在资源/API中注册接口" />
          </div>
        </template>
        <div v-else class="protocol-guide"><strong>{{ debugProtocol==='WEBSOCKET'?'WebSocket 会话':'gRPC Unary' }}</strong><p>{{ debugProtocol==='WEBSOCKET'?'连接 ws/wss 服务并实时收发文本或二进制消息。':'通过服务端 Reflection 动态读取 Proto 并调用接口。' }}</p></div>
      </aside>

      <main class="api-studio">
        <template v-if="debugProtocol==='HTTP'&&selectedApi">
          <header class="interface-tabs">
            <div class="opened-tab"><span :class="['method-text',requestMethodDraft]">{{ requestMethodDraft }}</span><b>{{ selectedApi.apiName }}</b><i v-if="requestDirty" class="unsaved-indicator" title="配置已修改，尚未保存"></i></div>
            <button class="icon-button" @click="showTip('新建接口请前往资源 / API 模块')">＋</button>
            <el-dropdown trigger="click" @command="handleMoreCommand">
              <button class="icon-button">•••</button>
              <template #dropdown><el-dropdown-menu><el-dropdown-item command="IMPORT_CURL">导入 cURL</el-dropdown-item><el-dropdown-item command="COPY_CURL">复制为 cURL</el-dropdown-item><el-dropdown-item command="RESET">重置当前请求</el-dropdown-item></el-dropdown-menu></template>
            </el-dropdown>
            <span class="top-spacer"></span>
            <el-select v-model="environmentId" class="environment-select" placeholder="请选择环境">
              <el-option v-for="item in environments" :key="item.id" :label="item.environmentName" :value="item.id" />
            </el-select>
            <button class="menu-button" @click="openEnvironmentManager">☰</button>
          </header>

          <nav class="mode-tabs">
            <button class="active">调试</button>
            <button @click="showTip('接口设计请前往资源 / API 编辑')">设计</button>
            <button @click="showTip('文档预览功能正在建设中')">文档预览</button>
            <button @click="caseDrawer=true">接口用例<sup v-if="requestCases.length">{{ requestCases.length }}</sup></button>
            <span></span><small>{{ selectedApi.apiCode }}</small>
          </nav>

          <section class="request-section">
            <div class="request-bar">
              <el-select v-model="requestMethodDraft" :class="['method-picker',requestMethodDraft]"><el-option v-for="method in requestMethods" :key="method" :label="method" :value="method" /></el-select>
              <span class="link-mark">↪</span>
              <el-input v-model="requestUrlDraft" placeholder="接口路径或完整 URL，支持 {{变量}}" />
              <el-button class="send-button" :disabled="selectedApi.status!==1" :loading="sending" @click="sendRequest"><el-icon><Promotion /></el-icon>发送</el-button>
              <el-button class="save-button" :disabled="!requestDirty" :loading="saving" @click="saveRequestConfig">保存</el-button>
            </div>

            <nav class="request-nav">
              <button v-for="item in requestTabs" :key="item.name" :class="{active:requestTab===item.name}" @click="requestTab=item.name">
                {{ item.label }}<sup v-if="tabCount(item.name)">{{ tabCount(item.name) }}</sup>
              </button>
            </nav>

            <div class="request-editor">
              <template v-if="requestTab==='params'">
                <div class="editor-heading"><h3>Query 参数</h3><button @click="openBatchEditor('params')">批量编辑</button></div>
                <div class="param-head"><span></span><span>参数名</span><span>参数值</span><span>类型</span><span>位置</span><span>说明</span><span></span></div>
                <div v-for="(item,index) in requestParams" :key="index" class="param-row">
                  <el-checkbox v-model="item.enabled" />
                  <el-input v-model="item.key" placeholder="参数名" />
                  <el-input v-model="item.value" placeholder="参数值" />
                  <el-select v-model="item.dataType"><el-option v-for="type in dataTypes" :key="type" :label="type" :value="type" /></el-select>
                  <el-select v-model="item.location"><el-option label="Query" value="query" /><el-option label="Path" value="path" /></el-select>
                  <el-input v-model="item.description" placeholder="参数说明" />
                  <el-button link type="danger" @click="requestParams.splice(index,1)">×</el-button>
                </div>
                <button class="add-row" @click="requestParams.push(blankParam())">添加参数</button>
              </template>

              <template v-else-if="requestTab==='body'">
                <div class="body-type-nav">
                  <button v-for="item in bodyTypes" :key="item.value" :class="{active:bodyType===item.value}" @click="selectBodyType(item.value)">{{ item.label }}</button>
                  <i>*</i>
                </div>
                <div v-if="bodyType!=='NONE'&&bodyType!=='BINARY'&&bodyType!=='MSGPACK'" class="body-tools">
                  <el-select v-model="bodyContentType" size="small"><el-option v-for="item in contentTypeOptions" :key="item" :label="item" :value="item" /></el-select>
                  <button @click="autoGenerateBody">自动生成</button>
                  <el-dropdown trigger="click" @command="insertBodyDynamicValue"><button>动态值⌄</button><template #dropdown><el-dropdown-menu><el-dropdown-item v-for="item in dynamicValues" :key="item.value" :command="item.value">{{ item.label }}　{{ item.value }}</el-dropdown-item></el-dropdown-menu></template></el-dropdown>
                  <button @click="formatRequestBody">格式化</button>
                </div>
                <div v-if="bodyType==='NONE'" class="body-empty">该请求没有 Body</div>
                <template v-else-if="bodyType==='FORM_DATA'||bodyType==='URLENCODED'">
                  <div class="body-head"><span></span><span>参数名</span><span>参数值</span><span>类型</span><span>说明</span><span></span></div>
                  <div v-for="(item,index) in bodyRows" :key="index" class="body-row">
                    <el-checkbox v-model="item.enabled" /><el-input v-model="item.key" placeholder="参数名" /><el-input v-model="item.value" placeholder="参数值" /><el-select v-model="item.dataType"><el-option v-for="type in dataTypes" :key="type" :label="type" :value="type" /></el-select><el-input v-model="item.description" placeholder="参数说明" /><el-button link type="danger" @click="bodyRows.splice(index,1)">×</el-button>
                  </div>
                  <div class="row-actions"><button class="add-row" @click="bodyRows.push(blankBodyRow())">添加参数</button><button @click="openBatchEditor('body')">批量编辑</button></div>
                </template>
                <template v-else-if="bodyType==='BINARY'||bodyType==='MSGPACK'">
                  <el-upload drag :auto-upload="false" :show-file-list="false" :on-change="handleBinaryFile">
                    <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
                    <div class="el-upload__text">{{ binaryName || '拖入文件，或点击选择文件' }}</div>
                    <template #tip><div class="el-upload__tip">文件将转换为 Base64 后由平台服务端发送，最大 10 MB</div></template>
                  </el-upload>
                </template>
                <el-input v-else v-model="requestBody" type="textarea" :rows="10" :placeholder="bodyPlaceholder" />
              </template>

              <template v-else-if="requestTab==='headers'">
                <div class="editor-heading"><h3>Headers</h3><span><button @click="showBuiltInHeaders=!showBuiltInHeaders">{{ showBuiltInHeaders?'隐藏':'显示' }} {{ builtInHeaders.length }} 个内置请求头</button><button @click="openBatchEditor('headers')">批量编辑</button></span></div>
                <div v-if="showBuiltInHeaders" class="builtin-headers">
                  <div v-for="item in builtInHeaders" :key="item.key"><el-checkbox :model-value="true" disabled /><span>{{ item.key }}</span><code>{{ item.value }}</code><small>系统自动生成</small></div>
                </div>
                <div class="header-head"><span></span><span>参数名</span><span>参数值</span><span>说明</span><span></span></div>
                <div v-for="(item,index) in requestHeaders" :key="index" class="header-row">
                  <el-checkbox v-model="item.enabled" /><el-input v-model="item.key" placeholder="Header Name" /><el-input v-model="item.value" placeholder="Value" /><el-input v-model="item.description" placeholder="请求头说明" /><el-button link type="danger" @click="requestHeaders.splice(index,1)">×</el-button>
                </div>
                <button class="add-row" @click="requestHeaders.push(blankHeader())">添加请求头</button>
              </template>

              <template v-else-if="requestTab==='cookies'">
                <div class="editor-heading"><h3>Cookies</h3><span><button @click="openGlobalCookieManager">Cookie 管理</button><button @click="openBatchEditor('cookies')">批量编辑</button></span></div>
                <div class="cookie-head"><span></span><span>名称</span><span>值</span><span>域</span><span></span></div>
                <div v-for="(item,index) in requestCookies" :key="index" class="cookie-row">
                  <el-checkbox v-model="item.enabled" />
                  <el-input v-model="item.key" placeholder="Cookie 名称" />
                  <el-input v-model="item.value" placeholder="Cookie 值，支持 {{变量}}" />
                  <el-input v-model="item.domain" placeholder="可选域名" />
                  <el-button link type="danger" @click="requestCookies.splice(index,1)">×</el-button>
                </div>
                <button class="add-row" @click="requestCookies.push(blankCookie())">添加 Cookie</button>
              </template>

              <template v-else-if="requestTab==='auth'">
                <div class="auth-editor">
                  <label>鉴权类型
                    <el-select v-model="authMode" @change="authDirty=true">
                      <el-option label="无鉴权" value="NONE" />
                      <el-option label="继承环境配置" value="INHERIT" />
                      <el-option label="Basic Auth" value="BASIC" />
                      <el-option label="Bearer Token" value="TOKEN" />
                      <el-option label="JWT Bearer" value="JWT_BEARER" />
                      <el-option label="OAuth 2.0 Access Token" value="OAUTH2" />
                      <el-option label="API Key" value="API_KEY" />
                      <el-option label="AK / SK" value="AK_SK" />
                    </el-select>
                  </label>
                  <template v-if="authMode==='BASIC'">
                    <label>用户名<el-input v-model="authForm.username" @input="authDirty=true" /></label>
                    <label>密码<el-input v-model="authForm.password" type="password" show-password @input="authDirty=true" /></label>
                  </template>
                  <template v-else-if="['TOKEN','JWT_BEARER','API_KEY'].includes(authMode)">
                    <label v-if="authMode==='API_KEY'">添加位置<el-select v-model="authForm.placement" @change="authDirty=true"><el-option label="Header" value="HEADER" /><el-option label="Query" value="QUERY" /><el-option label="Cookie" value="COOKIE" /></el-select></label>
                    <label>{{ authMode==='API_KEY'?'参数名称':'Header 名称' }}<el-input v-model="authForm.headerName" @input="authDirty=true" /></label>
                    <label v-if="authMode!=='API_KEY'">前缀<el-input v-model="authForm.prefix" placeholder="例如 Bearer " @input="authDirty=true" /></label>
                    <label class="auth-token">Token / Key<el-input v-model="authForm.token" type="password" show-password placeholder="未修改时继续使用平台已保存密钥" @input="authDirty=true" /></label>
                  </template>
                  <template v-else-if="authMode==='OAUTH2'">
                    <label class="auth-token">已有 Access Token（可选）<el-input v-model="authForm.token" type="password" show-password placeholder="填写后直接使用；留空则自动请求 Token" @input="authDirty=true" /></label>
                    <label class="auth-token">Token URL<el-input v-model="authForm.tokenUrl" placeholder="https://auth.example.com/oauth/token" @input="authDirty=true" /></label>
                    <label>Grant Type<el-select v-model="authForm.grantType" @change="authDirty=true"><el-option label="Client Credentials" value="client_credentials" /><el-option label="Password" value="password" /><el-option label="Refresh Token" value="refresh_token" /></el-select></label>
                    <label>客户端认证<el-select v-model="authForm.clientAuth" @change="authDirty=true"><el-option label="请求体（client_secret_post）" value="BODY" /><el-option label="Basic Header（client_secret_basic）" value="BASIC" /></el-select></label>
                    <label>Client ID<el-input v-model="authForm.clientId" @input="authDirty=true" /></label>
                    <label>Client Secret<el-input v-model="authForm.clientSecret" type="password" show-password @input="authDirty=true" /></label>
                    <label v-if="authForm.grantType==='password'">资源所有者用户名<el-input v-model="authForm.username" @input="authDirty=true" /></label>
                    <label v-if="authForm.grantType==='password'">资源所有者密码<el-input v-model="authForm.password" type="password" show-password @input="authDirty=true" /></label>
                    <label v-if="authForm.grantType==='refresh_token'" class="auth-token">Refresh Token<el-input v-model="authForm.refreshToken" type="password" show-password @input="authDirty=true" /></label>
                    <label>Scope<el-input v-model="authForm.scope" placeholder="read write" @input="authDirty=true" /></label>
                    <label>Audience<el-input v-model="authForm.audience" placeholder="可选" @input="authDirty=true" /></label>
                    <label>Token 字段<el-input v-model="authForm.tokenField" placeholder="access_token" @input="authDirty=true" /></label>
                    <label>请求 Header<el-input v-model="authForm.headerName" placeholder="Authorization" @input="authDirty=true" /></label>
                  </template>
                  <template v-else-if="authMode==='AK_SK'">
                    <label>AK Header<el-input v-model="authForm.akHeader" @input="authDirty=true" /></label>
                    <label>Access Key<el-input v-model="authForm.accessKey" type="password" show-password @input="authDirty=true" /></label>
                    <label>SK Header<el-input v-model="authForm.skHeader" @input="authDirty=true" /></label>
                    <label>Secret Key<el-input v-model="authForm.secretKey" type="password" show-password @input="authDirty=true" /></label>
                  </template>
                  <div v-if="authMode!=='NONE'" class="auth-hint"><el-icon><Lock /></el-icon> 密钥由平台加密保存；留空且不修改时继续使用原配置。</div>
                </div>
              </template>

              <template v-else-if="requestTab==='settings'">
                <div class="request-settings">
                  <div class="setting-row">
                    <span>SSL 证书验证 <i title="关闭后允许调试使用自签名证书的 HTTPS 接口">?</i></span>
                    <el-switch v-model="requestSettings.sslVerify" />
                    <button @click="showTip('证书管理将在环境配置模块中统一管理')">证书管理</button>
                  </div>
                  <div class="setting-row">
                    <span>自动跟随重定向 <i title="自动处理接口返回的 3xx 跳转">?</i></span>
                    <el-switch v-model="requestSettings.followRedirects" />
                    <button @click="showTip('当前配置仅作用于此接口')">通用设置</button>
                  </div>
                  <div class="setting-row">
                    <span>兼容带注释的 JSON <i title="允许 JSON 请求体包含 // 或 /* */ 注释">?</i></span>
                    <el-switch v-model="requestSettings.compatibleJsonComments" />
                    <button @click="showTip('当前配置仅作用于此接口')">跟随项目设置</button>
                  </div>
                  <div class="setting-row">
                    <span>URL 自动编码 <i title="发送前自动编码 URL 中的空格和中文字符">?</i></span>
                    <el-select v-model="requestSettings.urlAutoEncode">
                      <el-option label="跟随项目设置" value="PROJECT" />
                      <el-option label="开启" value="ENABLED" />
                      <el-option label="关闭" value="DISABLED" />
                    </el-select>
                  </div>
                </div>
              </template>

              <template v-else-if="requestTab==='pre'">
                <el-dropdown trigger="click" placement="bottom-start" @command="addPreOperation">
                  <button class="add-operation">添加前置操作⌄</button>
                  <template #dropdown>
                    <el-dropdown-menu class="operation-menu">
                      <el-dropdown-item disabled>新增</el-dropdown-item>
                      <el-dropdown-item command="DATABASE">▱　数据库操作</el-dropdown-item>
                      <el-dropdown-item command="SCRIPT">♧　脚本</el-dropdown-item>
                      <el-dropdown-item command="SCRIPT_LIBRARY">◉　脚本库</el-dropdown-item>
                      <el-dropdown-item command="WAIT">◷　等待时间</el-dropdown-item>
                      <el-dropdown-item divided disabled>导入</el-dropdown-item>
                      <el-dropdown-item command="IMPORT_API">↪　从其它接口/用例/目录导入</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
                <div class="operation-list">
                  <article class="operation-card builtin"><span class="drag-mark">⠿</span><strong>变量替换 &amp; 继承父级</strong><em>1/1</em><b>›</b></article>
                  <article v-for="(operation,index) in preOperations" :key="operation.id" class="operation-wrap">
                    <div class="operation-card" @click="expandedOperation=expandedOperation===operation.id?null:operation.id">
                      <span class="drag-mark">⠿</span><strong>{{ operationName(operation.type) }}</strong><em>{{ operation.enabled?'1/1':'0/1' }}</em><el-switch v-model="operation.enabled" size="small" @click.stop /><button @click.stop="preOperations.splice(index,1)">×</button><b>{{ expandedOperation===operation.id?'⌄':'›' }}</b>
                    </div>
                    <div v-if="expandedOperation===operation.id" class="operation-config">
                      <label v-if="operation.type==='WAIT'">等待时长 <el-input-number v-model="operation.delayMs" :min="0" :max="10000" :step="100" /> ms</label>
                      <template v-else-if="operation.type==='DATABASE'"><label>JDBC URL<el-input v-model="operation.jdbcUrl" placeholder="jdbc:mysql://host:3306/database 或 {{DB_URL}}" /></label><label>用户名<el-input v-model="operation.username" placeholder="{{DB_USER}}" /></label><label>密码<el-input v-model="operation.password" type="password" show-password placeholder="{{DB_PASSWORD}}" /></label><label>变量前缀（可选）<el-input v-model="operation.variablePrefix" placeholder="db_" /></label><label>SQL 语句<el-input v-model="operation.content" type="textarea" :rows="3" placeholder="只允许 SELECT / WITH / SHOW / DESCRIBE / EXPLAIN" /></label></template>
                      <label v-else-if="operation.type==='SCRIPT'">前置 JavaScript<el-input v-model="operation.content" type="textarea" :rows="5" placeholder="pm.variables.set('token', 'value');&#10;console.log('准备完成');" /></label>
                      <label v-else-if="operation.type==='SCRIPT_LIBRARY'">脚本库内容<el-input v-model="operation.content" type="textarea" :rows="5" placeholder="粘贴或编写可复用 JavaScript" /></label>
                      <label v-else>来源接口<el-select v-model="operation.sourceApiId" filterable placeholder="请选择平台接口"><el-option v-for="api in apis" :key="api.id" :label="api.apiName" :value="api.id" /></el-select></label>
                      <small v-if="operation.type==='DATABASE'">数据库操作强制只读、10 秒超时且最多返回 100 行；建议凭据使用环境变量占位符。</small>
                      <small v-else-if="['SCRIPT','SCRIPT_LIBRARY'].includes(operation.type)">支持 pm.variables、pm.environment、pm.request、console；脚本在隔离环境中执行，最长 3 秒。</small>
                    </div>
                  </article>
                </div>
              </template>

              <template v-else-if="requestTab==='post'">
                <div class="contract-row"><span>校验响应（契约测试）</span><el-switch v-model="contractValidation.enabled" active-text="开启" inactive-text="关闭" /><el-select v-model="contractValidation.expectedStatus"><el-option v-for="status in contractStatuses" :key="status.value" :label="status.label" :value="status.value" /></el-select><el-input-number v-model="contractValidation.maxResponseTimeMs" :min="0" :max="600000" :step="100" controls-position="right" placeholder="最大响应时间" /><el-input v-model="contractValidation.expectedContentType" placeholder="期望 Content-Type，可留空" /></div>
                <el-dropdown trigger="click" placement="bottom-start" @command="addPostOperation">
                  <button class="add-operation">添加后置操作⌄</button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="ASSERT">✓　断言</el-dropdown-item>
                      <el-dropdown-item command="EXTRACT">↗　提取变量</el-dropdown-item>
                      <el-dropdown-item command="WAIT">◷　等待时间</el-dropdown-item>
                      <el-dropdown-item command="DATABASE">▱　数据库操作</el-dropdown-item>
                      <el-dropdown-item command="SCRIPT">♧　脚本</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
                <div class="operation-list">
                  <article v-for="(operation,index) in postOperations" :key="operation.id" class="operation-wrap">
                    <div class="operation-card" @click="expandedPostOperation=expandedPostOperation===operation.id?null:operation.id">
                      <span class="drag-mark">⠿</span><strong>{{ operationName(operation.type) }}</strong><em>{{ operation.enabled?'1/1':'0/1' }}</em><el-switch v-model="operation.enabled" size="small" @click.stop /><button @click.stop="postOperations.splice(index,1)">×</button><b>{{ expandedPostOperation===operation.id?'⌄':'›' }}</b>
                    </div>
                    <div v-if="expandedPostOperation===operation.id" class="operation-config">
                      <template v-if="operation.type==='ASSERT'">
                        <label>数据来源<el-select v-model="operation.source"><el-option label="响应状态码" value="STATUS" /><el-option label="响应 JSONPath" value="BODY" /><el-option label="响应 Header" value="HEADER" /><el-option label="响应时间" value="TIME" /></el-select></label>
                        <label v-if="operation.source==='BODY'">JSONPath<el-input v-model="operation.expression" placeholder="$.data.code" /></label>
                        <label v-else-if="operation.source==='HEADER'">Header 名称<el-input v-model="operation.expression" placeholder="Content-Type" /></label>
                        <label>比较方式<el-select v-model="operation.operator"><el-option label="等于" value="EQUALS" /><el-option label="不等于" value="NOT_EQUALS" /><el-option label="包含" value="CONTAINS" /><el-option label="存在" value="EXISTS" /><el-option label="小于" value="LESS_THAN" /><el-option label="大于" value="GREATER_THAN" /></el-select></label>
                        <label>期望值<el-input v-model="operation.expected" placeholder="例如 200" /></label>
                      </template>
                      <template v-else-if="operation.type==='EXTRACT'">
                        <label>变量名称<el-input v-model="operation.variableName" placeholder="token" /></label>
                        <label>JSONPath<el-input v-model="operation.expression" placeholder="$.data.accessToken" /></label>
                      </template>
                      <label v-else-if="operation.type==='WAIT'">等待时长<el-input-number v-model="operation.delayMs" :min="0" :max="10000" :step="100" /> ms</label>
                      <template v-else-if="operation.type==='DATABASE'"><label>JDBC URL<el-input v-model="operation.jdbcUrl" placeholder="jdbc:mysql://host:3306/database 或 {{DB_URL}}" /></label><label>用户名<el-input v-model="operation.username" placeholder="{{DB_USER}}" /></label><label>密码<el-input v-model="operation.password" type="password" show-password placeholder="{{DB_PASSWORD}}" /></label><label>变量前缀（可选）<el-input v-model="operation.variablePrefix" placeholder="db_" /></label><label>SQL 语句<el-input v-model="operation.content" type="textarea" :rows="3" placeholder="只允许只读查询" /></label></template>
                      <label v-else>后置 JavaScript<el-input v-model="operation.content" type="textarea" :rows="5" placeholder="pm.test('状态码正确', function () {&#10;  pm.expect(pm.response.code).to.equal(200);&#10;});" /></label>
                      <small v-if="operation.type==='DATABASE'">数据库操作强制只读、10 秒超时且最多返回 100 行。</small>
                      <small v-else-if="operation.type==='SCRIPT'">支持 pm.response、pm.variables、pm.test 与 pm.expect；脚本断言会合并到响应断言。</small>
                    </div>
                  </article>
                  <LuxEmpty v-if="!postOperations.length" title="暂无后置操作" description="可添加响应断言、变量提取、等待、数据库或脚本操作" />
                </div>
              </template>
            </div>
          </section>

          <div class="split-handle">•••</div>

          <section class="response-section">
            <header><strong>返回响应</strong><div><button class="history-button" @click="openHistory">请求历史</button><el-button v-if="response?.executionId" link type="primary" @click="generateSkillFromRestResponse">生成 Skill</el-button><template v-if="response"><span :class="{ok:response.successful}">{{ response.successful?'成功':'失败' }} ({{ response.status }})</span><b>{{ response.costTime }} ms</b></template></div></header>
            <nav v-if="response" class="response-nav"><button :class="{active:responseTab==='body'}" @click="responseTab='body'">Body</button><button :class="{active:responseTab==='headers'}" @click="responseTab='headers'">Headers</button><button :class="{active:responseTab==='request'}" @click="responseTab='request'">实际请求</button><button :class="{active:responseTab==='assertions'}" @click="responseTab='assertions'">断言 {{ response.assertions?.filter(item=>item.passed).length||0 }}/{{ response.assertions?.length||0 }}</button><button :class="{active:responseTab==='variables'}" @click="responseTab='variables'">变量</button><button :class="{active:responseTab==='operations'}" @click="responseTab='operations'">执行记录 {{ response.operationResults?.length||0 }}</button></nav>
            <pre v-if="response">{{ responseContent }}</pre>
            <div v-else class="response-empty"><span><el-icon><Promotion /></el-icon></span><p>点击“发送”按钮获取返回结果</p></div>
          </section>
        </template>
        <section v-else-if="debugProtocol==='WEBSOCKET'" class="protocol-studio">
          <header class="protocol-header"><div><strong>WebSocket 调试</strong><small>支持自定义握手 Header、文本与 Base64 二进制消息</small></div><span :class="['connection-state',wsStatus.toLowerCase()]">{{ wsStatus }}</span></header>
          <div class="protocol-connect-bar"><el-input v-model="wsUrl" placeholder="ws://127.0.0.1:8080/socket" /><el-button v-if="wsStatus!=='CONNECTED'" type="primary" :loading="wsConnecting" @click="connectWebSocketSession">连接</el-button><el-button v-else type="danger" plain @click="disconnectWebSocketSession">断开</el-button></div>
          <div class="protocol-config">
            <div class="editor-heading"><h3>握手 Headers</h3><button @click="wsHeaders.push(blankHeader())">添加 Header</button></div>
            <div class="header-head"><span></span><span>名称</span><span>值</span><span>说明</span><span></span></div>
            <div v-for="(item,index) in wsHeaders" :key="index" class="header-row"><el-checkbox v-model="item.enabled" /><el-input v-model="item.key" /><el-input v-model="item.value" /><el-input v-model="item.description" /><el-button link type="danger" @click="wsHeaders.splice(index,1)">×</el-button></div>
          </div>
          <div class="ws-workspace">
            <div class="ws-messages"><header><strong>消息记录</strong><button @click="wsMessages=[]">清空</button></header><div class="ws-message-list"><article v-for="item in wsMessages" :key="item.id" :class="item.direction.toLowerCase()"><span>{{ item.direction }} · {{ item.type }}</span><time>{{ formatDate(item.time) }}</time><pre>{{ item.content }}</pre></article><LuxEmpty v-if="!wsMessages.length" title="暂无消息" description="连接成功后发送或等待服务端消息" /></div></div>
            <div class="ws-compose"><div><el-radio-group v-model="wsMessageType"><el-radio-button label="TEXT">Text</el-radio-button><el-radio-button label="BINARY">Binary(Base64)</el-radio-button></el-radio-group></div><el-input v-model="wsMessage" type="textarea" :rows="7" :placeholder="wsMessageType==='TEXT'?'输入要发送的文本消息':'输入 Base64 二进制内容'" /><el-button type="primary" :disabled="wsStatus!=='CONNECTED'||!wsMessage" :loading="wsSending" @click="sendWebSocketMessage">发送消息</el-button></div>
          </div>
        </section>
        <section v-else-if="debugProtocol==='GRPC'" class="protocol-studio">
          <header class="protocol-header"><div><strong>gRPC 动态调试</strong><small>依赖目标服务开启 Server Reflection，当前支持 Unary 方法</small></div><span class="connection-state">REFLECTION</span></header>
          <div class="grpc-connect-grid"><label>目标地址<el-input v-model="grpcForm.target" placeholder="127.0.0.1:9090" /></label><label>完整方法<el-input v-model="grpcForm.method" placeholder="package.Service/Method" /></label><label>超时（毫秒）<el-input-number v-model="grpcForm.timeoutMs" :min="1000" :max="120000" :step="1000" /></label><label>连接方式<el-switch v-model="grpcForm.plaintext" active-text="明文" inactive-text="TLS" /></label></div>
          <div class="grpc-workspace">
            <div><div class="editor-heading"><h3>Metadata</h3><button @click="grpcMetadata.push(blankHeader())">添加 Metadata</button></div><div class="header-head"><span></span><span>名称</span><span>值</span><span>说明</span><span></span></div><div v-for="(item,index) in grpcMetadata" :key="index" class="header-row"><el-checkbox v-model="item.enabled" /><el-input v-model="item.key" /><el-input v-model="item.value" /><el-input v-model="item.description" /><el-button link type="danger" @click="grpcMetadata.splice(index,1)">×</el-button></div><h3>请求消息（JSON）</h3><el-input v-model="grpcForm.body" type="textarea" :rows="10" /><el-button type="primary" :loading="grpcInvoking" @click="invokeGrpcRequest">调用 gRPC</el-button></div>
            <div class="grpc-response"><header><strong>响应结果</strong><span v-if="grpcResponse">{{ grpcResponse.costTime }} ms</span></header><pre v-if="grpcResponse">{{ prettyGrpcResponse }}</pre><LuxEmpty v-else title="暂无响应" description="填写目标服务和方法后发起 Unary 调用" /></div>
          </div>
        </section>
        <LuxEmpty v-else title="请选择接口" description="从左侧平台接口列表选择一个接口开始调试" />
      </main>
    </section>

    <el-dialog v-model="environmentDialog" title="环境管理" width="760px">
      <div class="environment-manager">
        <aside>
          <button v-for="item in environments" :key="item.id" :class="{active:editingEnvironment.id===item.id}" @click="editEnvironment(item)"><strong>{{ item.environmentName }}</strong><small>{{ item.environmentCode }}</small></button>
          <button class="new-environment" @click="newEnvironment">＋ 新建环境</button>
        </aside>
        <main>
          <div class="environment-fields">
            <label>环境名称<el-input v-model="editingEnvironment.environmentName" /></label>
            <label>环境编码<el-input v-model="editingEnvironment.environmentCode" /></label>
            <label class="base-url">前置 URL<el-input v-model="editingEnvironment.baseUrl" placeholder="https://api.example.com" /></label>
            <label><el-checkbox v-model="editingEnvironment.defaultEnvironment" :true-value="1" :false-value="0" /> 设为默认环境</label>
          </div>
          <h4>环境变量 <small v-pre>在请求中使用 {{变量名}}</small></h4>
          <div class="variable-head"><span>变量名</span><span>当前值</span><span></span></div>
          <div v-for="(item,index) in environmentVariables" :key="index" class="variable-row"><el-input v-model="item.key" placeholder="变量名" /><el-input v-model="item.value" type="password" show-password placeholder="变量值" /><el-button link type="danger" @click="environmentVariables.splice(index,1)">×</el-button></div>
          <button class="add-row" @click="environmentVariables.push({key:'',value:''})">添加变量</button>
        </main>
      </div>
      <template #footer><el-button v-if="editingEnvironment.id&&environments.length>1" type="danger" plain @click="removeEnvironment">删除环境</el-button><span class="dialog-spacer"></span><el-button @click="environmentDialog=false">取消</el-button><el-button type="primary" :loading="environmentSaving" @click="saveEnvironment">保存环境</el-button></template>
    </el-dialog>

    <el-dialog v-model="batchDialog" :title="`批量编辑 · ${batchTitle}`" width="650px">
      <p class="dialog-tip">每行一个参数，格式为“名称: 值”或“名称=值”；以 # 开头的行会被忽略。</p>
      <el-input v-model="batchText" type="textarea" :rows="14" placeholder="pageNum: 1&#10;pageSize: 20" />
      <template #footer><el-button @click="batchDialog=false">取消</el-button><el-button type="primary" @click="applyBatchEditor">应用</el-button></template>
    </el-dialog>

    <el-dialog v-model="curlImportDialog" title="导入 cURL" width="760px">
      <p class="dialog-tip">粘贴 cURL 命令后，将解析请求方法、地址、Query、Headers、Cookies、鉴权及 Body，并覆盖当前调试配置。</p>
      <el-input v-model="curlText" type="textarea" :rows="16" placeholder="curl --request POST 'https://api.example.com/users?page=1' --header 'Content-Type: application/json' --data-raw '{&quot;name&quot;:&quot;demo&quot;}'" />
      <template #footer><el-button @click="curlImportDialog=false">取消</el-button><el-button type="primary" @click="applyCurlImport">解析并载入</el-button></template>
    </el-dialog>

    <el-dialog v-model="cookieManagerDialog" title="Cookie 管理" width="760px">
      <div class="cookie-manager">
        <div class="cookie-manager-head"><span>当前环境：{{ currentEnvironment?.environmentName||'未选择' }}</span><el-switch v-model="globalCookiesEnabled" active-text="启用全局 Cookie" /></div>
        <div class="cookie-head"><span></span><span>名称</span><span>值</span><span>域</span><span></span></div>
        <div v-for="(item,index) in globalCookies" :key="index" class="cookie-row">
          <el-checkbox v-model="item.enabled" /><el-input v-model="item.key" placeholder="Cookie 名称" /><el-input v-model="item.value" type="password" show-password placeholder="Cookie 值" /><el-input v-model="item.domain" placeholder="可选域名" /><el-button link type="danger" @click="globalCookies.splice(index,1)">×</el-button>
        </div>
        <button class="add-row" @click="globalCookies.push(blankCookie())">＋ 新建 Cookie</button>
      </div>
      <template #footer><el-button @click="cookieManagerDialog=false">取消</el-button><el-button type="primary" :loading="environmentSaving" @click="saveGlobalCookies">保存 Cookie</el-button></template>
    </el-dialog>

    <el-drawer v-model="historyDrawer" title="请求历史" size="720px">
      <div v-loading="historyLoading" class="history-list">
        <div class="history-filters"><el-input v-model="historyKeyword" clearable placeholder="搜索操作人或请求参数"><template #prefix><el-icon><Search /></el-icon></template></el-input><el-select v-model="historyStatus"><el-option label="全部状态" value="ALL" /><el-option label="成功" value="SUCCESS" /><el-option label="失败" value="FAILED" /></el-select></div>
        <article v-for="item in filteredHistoryItems" :key="item.id"><header><strong>HTTP {{ item.responseStatus }}</strong><span>{{ item.costTime }} ms</span></header><p>{{ formatDate(item.callTime) }} · {{ item.operator }}</p><pre>{{ prettyLogParams(item.requestParam) }}</pre><footer><el-button link @click="restoreHistory(item)">载入为当前请求</el-button></footer></article>
        <LuxEmpty v-if="!historyLoading&&!filteredHistoryItems.length" title="暂无请求历史" description="发送接口请求后会自动记录，最多展示最近 500 条" />
      </div>
    </el-drawer>

    <el-drawer v-model="caseDrawer" title="接口用例" size="520px">
      <div class="case-toolbar"><el-button type="primary" @click="createRequestCase">保存当前配置为用例</el-button><span>用例会保存参数、Body、鉴权方式及前后置操作。</span></div>
      <div class="case-list">
        <article v-for="item in requestCases" :key="item.id" :class="{active:activeCaseId===item.id}">
          <button class="case-main" @click="applyRequestCase(item)"><strong>{{ item.name }}</strong><small>更新于 {{ formatDate(item.updatedAt) }}</small></button>
          <el-button link @click="overwriteRequestCase(item)">覆盖</el-button>
          <el-button link type="danger" @click="deleteRequestCase(item)">删除</el-button>
        </article>
        <LuxEmpty v-if="!requestCases.length" title="暂无接口用例" description="把调试完成的请求保存为用例，可随时一键复用" />
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { Lock, Promotion, Refresh, Search, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { callApi, closeDebugWebSocket, connectDebugWebSocket, createApiEnvironment, deleteApiEnvironment, getApiEnvironments, getApiLogs, getApis, getDebugWebSocketMessages, invokeDebugGrpc, sendDebugWebSocket, updateApi, updateApiEnvironment } from '../../api/apimgr'
import { generateSkillFromDebug } from '../../api/skill'
import LuxEmpty from '../../components/LuxEmpty.vue'
import { addOperationLog } from '../../utils/audit'

const router=useRouter()

const requestTabs=[{name:'params',label:'Params'},{name:'body',label:'Body'},{name:'headers',label:'Headers'},{name:'cookies',label:'Cookies'},{name:'auth',label:'Auth'},{name:'pre',label:'前置操作'},{name:'post',label:'后置操作'},{name:'settings',label:'设置'}]
const debugProtocols=[{label:'HTTP',value:'HTTP'},{label:'WebSocket',value:'WEBSOCKET'},{label:'gRPC',value:'GRPC'}]
const bodyTypes=[{label:'none',value:'NONE'},{label:'form-data',value:'FORM_DATA'},{label:'x-www-form-urlencoded',value:'URLENCODED'},{label:'JSON',value:'JSON'},{label:'XML',value:'XML'},{label:'Text',value:'TEXT'},{label:'Binary',value:'BINARY'},{label:'GraphQL',value:'GRAPHQL'},{label:'msgpack',value:'MSGPACK'}]
const requestMethods=['GET','POST','PUT','PATCH','DELETE','HEAD','OPTIONS']
const dataTypes=['String','Number','Boolean','JSON']
const contentTypeOptions=['application/json','application/xml','text/plain','application/graphql','application/x-www-form-urlencoded','multipart/form-data']
const dynamicValues=[{label:'当前时间戳',value:'{{$timestamp}}'},{label:'ISO 时间',value:'{{$isoTimestamp}}'},{label:'UUID',value:'{{$uuid}}'},{label:'随机整数',value:'{{$randomInt}}'},{label:'随机字符串',value:'{{$randomString}}'},{label:'当前日期',value:'{{$date}}'}]
const contractStatuses=[{label:'成功 (200)',value:'200'},{label:'创建成功 (201)',value:'201'},{label:'无内容 (204)',value:'204'},{label:'任意 2xx',value:'2xx'}]
const apis=ref([]),apiLoading=ref(false),apiKeyword=ref(''),statusFilter=ref('ALL'),selectedApi=ref(null)
const debugProtocol=ref('HTTP')
const environments=ref([]),environmentId=ref(''),environmentDialog=ref(false),environmentSaving=ref(false)
const editingEnvironment=ref({}),environmentVariables=ref([])
const requestTab=ref('params'),responseTab=ref('body')
const requestMethodDraft=ref('GET'),requestUrlDraft=ref('')
const requestParams=ref([]),requestHeaders=ref([]),requestBody=ref('{}'),bodyType=ref('NONE'),bodyRows=ref([]),binaryName=ref('')
const bodyContentType=ref('application/json'),showBuiltInHeaders=ref(false)
const requestCookies=ref([])
const preOperations=ref([]),expandedOperation=ref(null)
const postOperations=ref([]),expandedPostOperation=ref(null)
const authMode=ref('NONE'),authForm=ref({}),authDirty=ref(false)
const contractValidation=ref({enabled:true,expectedStatus:'200',maxResponseTimeMs:0,expectedContentType:''})
const defaultRequestSettings=()=>({sslVerify:false,followRedirects:true,compatibleJsonComments:false,urlAutoEncode:'PROJECT'})
const requestSettings=ref(defaultRequestSettings())
const sending=ref(false),saving=ref(false),response=ref(null)
const historyDrawer=ref(false),historyLoading=ref(false),historyItems=ref([])
const historyKeyword=ref(''),historyStatus=ref('ALL')
const caseDrawer=ref(false),requestCases=ref([]),activeCaseId=ref('')
const batchDialog=ref(false),batchSection=ref('params'),batchText=ref('')
const curlImportDialog=ref(false),curlText=ref('')
const cookieManagerDialog=ref(false),globalCookiesEnabled=ref(false),globalCookies=ref([])
const wsUrl=ref(''),wsHeaders=ref([]),wsStatus=ref('DISCONNECTED'),wsSessionId=ref(''),wsMessages=ref([]),wsMessage=ref(''),wsMessageType=ref('TEXT'),wsConnecting=ref(false),wsSending=ref(false)
let wsPollTimer=null
const grpcForm=ref({target:'',method:'',body:'{}',plaintext:true,timeoutMs:15000}),grpcMetadata=ref([]),grpcInvoking=ref(false),grpcResponse=ref(null)
const savedRequestFingerprint=ref('')
const requestStateFingerprint=computed(()=>JSON.stringify({
  method:requestMethodDraft.value,
  url:requestUrlDraft.value,
  params:requestParams.value,
  headers:requestHeaders.value,
  body:requestBody.value,
  bodyType:bodyType.value,
  bodyRows:bodyRows.value,
  contentType:bodyContentType.value,
  cookies:requestCookies.value,
  preOperations:preOperations.value,
  postOperations:postOperations.value,
  contract:contractValidation.value,
  settings:requestSettings.value,
  environmentId:environmentId.value,
  cases:requestCases.value,
  authMode:authMode.value,
  authForm:authForm.value,
  authDirty:authDirty.value
}))
const requestDirty=computed(()=>Boolean(selectedApi.value)&&Boolean(savedRequestFingerprint.value)&&savedRequestFingerprint.value!==requestStateFingerprint.value)
const markRequestSaved=()=>{savedRequestFingerprint.value=requestStateFingerprint.value}
const filteredApis=computed(()=>{
  const keyword=apiKeyword.value.trim().toLowerCase()
  return apis.value.filter(api=>(statusFilter.value!=='ENABLED'||api.status===1)&&(!keyword||[api.apiName,api.apiCode,api.requestUrl,api.vendor].some(value=>String(value||'').toLowerCase().includes(keyword))))
})
const prettyResponse=computed(()=>{if(!response.value)return '';try{return JSON.stringify(JSON.parse(response.value.body||'{}'),null,2)}catch{return response.value.body||''}})
const prettyHeaders=computed(()=>response.value?JSON.stringify(response.value.headers||{},null,2):'')
const prettyGrpcResponse=computed(()=>{if(!grpcResponse.value)return '';try{return JSON.stringify({...grpcResponse.value,response:JSON.parse(grpcResponse.value.response||'{}')},null,2)}catch{return JSON.stringify(grpcResponse.value,null,2)}})
const currentEnvironment=computed(()=>environments.value.find(item=>item.id===environmentId.value)||null)
const batchTitle=computed(()=>({params:'Params',headers:'Headers',cookies:'Cookies',body:'Body'}[batchSection.value]||'参数'))
const builtInHeaders=computed(()=>{
  const values=[{key:'Accept',value:'*/*'},{key:'User-Agent',value:'Aegis-API-Debugger/1.0'},{key:'Host',value:'发送时自动计算'}]
  if(bodyType.value!=='NONE') values.push({key:'Content-Type',value:bodyContentType.value})
  if(authMode.value!=='NONE'&&authMode.value!=='INHERIT') values.push({key:'Authorization / API Key',value:'******'})
  if(requestCookies.value.some(item=>item.enabled&&item.key.trim())||globalCookiesEnabled.value) values.push({key:'Cookie',value:'******'})
  values.push({key:'Content-Length',value:'发送时自动计算'})
  return values
})
const filteredHistoryItems=computed(()=>{
  const keyword=historyKeyword.value.trim().toLowerCase()
  return historyItems.value.filter(item=>{
    const successful=Number(item.responseStatus)>=200&&Number(item.responseStatus)<400
    if(historyStatus.value==='SUCCESS'&&!successful) return false
    if(historyStatus.value==='FAILED'&&successful) return false
    return !keyword||[item.operator,item.requestParam,item.responseStatus].some(value=>String(value||'').toLowerCase().includes(keyword))
  })
})
const responseContent=computed(()=>{
  if(!response.value) return ''
  if(responseTab.value==='headers') return prettyHeaders.value
  if(responseTab.value==='request') return JSON.stringify(response.value.request||{},null,2)
  if(responseTab.value==='assertions') return JSON.stringify(response.value.assertions||[],null,2)
  if(responseTab.value==='variables') return JSON.stringify(response.value.variables||{},null,2)
  if(responseTab.value==='operations') return JSON.stringify(response.value.operationResults||[],null,2)
  return prettyResponse.value
})
const bodyPlaceholder=computed(()=>({JSON:'请输入 JSON 请求体',XML:'请输入 XML 内容',TEXT:'请输入文本内容',GRAPHQL:'请输入 GraphQL Query'}[bodyType.value]||'请输入请求内容'))
const readJson=(text,fallback={})=>{try{const value=JSON.parse(text||'{}');return value&&typeof value==='object'&&!Array.isArray(value)?value:fallback}catch{return fallback}}
const stripJsonComments=text=>{
  let result='',inString=false,escaped=false,lineComment=false,blockComment=false
  for(let index=0;index<text.length;index++){
    const current=text[index],next=text[index+1]
    if(lineComment){if(current==='\n'){lineComment=false;result+=current}continue}
    if(blockComment){if(current==='*'&&next==='/'){blockComment=false;index++}continue}
    if(inString){
      result+=current
      if(escaped) escaped=false
      else if(current==='\\') escaped=true
      else if(current==='"') inString=false
      continue
    }
    if(current==='"'){inString=true;result+=current;continue}
    if(current==='/'&&next==='/'){lineComment=true;index++;continue}
    if(current==='/'&&next==='*'){blockComment=true;index++;continue}
    result+=current
  }
  return result
}
const parseBodyJson=(text,fallback=null)=>{
  try{return JSON.parse(requestSettings.value.compatibleJsonComments?stripJsonComments(text||'{}'):text||'{}')}catch{return fallback}
}
const displayValue=value=>typeof value==='string'?value:JSON.stringify(value)
const inferType=value=>typeof value==='number'?'Number':typeof value==='boolean'?'Boolean':typeof value==='object'?'JSON':'String'
const blankParam=()=>({enabled:true,location:'query',key:'',value:'',dataType:'String',description:''})
const blankHeader=()=>({enabled:true,key:'',value:'',description:''})
const blankCookie=()=>({enabled:true,key:'',value:'',domain:''})
const blankBodyRow=()=>({enabled:true,key:'',value:'',dataType:'String',description:''})
const toRows=(values,location)=>Object.entries(values||{}).map(([key,value])=>({enabled:true,location,key,value:displayValue(value),dataType:inferType(value),description:''}))
const toHeaderRows=values=>Object.entries(values||{}).map(([key,value])=>({enabled:true,key,value:displayValue(value),description:''}))
const toCookieRows=values=>Object.entries(values||{}).map(([key,value])=>({enabled:true,key,value:displayValue(value),domain:''}))
const defaultContentType=type=>({JSON:'application/json',XML:'application/xml',TEXT:'text/plain',GRAPHQL:'application/graphql',URLENCODED:'application/x-www-form-urlencoded',FORM_DATA:'multipart/form-data'}[type]||'application/json')
const parseTypedValue=item=>{
  if(item.dataType==='String') return item.value
  if(item.dataType==='Number') return Number(item.value||0)
  if(item.dataType==='Boolean') return ['true','1','yes'].includes(String(item.value).toLowerCase())
  try{return JSON.parse(item.value||'{}')}catch{throw new Error(`参数 ${item.key||''} 的 JSON 格式不正确`)}
}
const applyRequestConfig=(defaults,api=selectedApi.value)=>{
  const structured=['__path','__query','__headers','__body'].some(key=>Object.hasOwn(defaults,key))
  requestParams.value=structured?[...toRows(defaults.__path,'path'),...toRows(defaults.__query,'query')]:(api.requestMethod==='GET'?toRows(defaults,'query'):[])
  requestHeaders.value=structured?toHeaderRows(defaults.__headers):[]
  requestCookies.value=structured?toCookieRows(defaults.__cookies):[]
  bodyType.value=structured?(defaults.__bodyType||(api.requestMethod==='GET'?'NONE':'JSON')):(api.requestMethod==='GET'?'NONE':'JSON')
  bodyContentType.value=defaults.__contentType||requestHeaders.value.find(item=>item.key.toLowerCase()==='content-type')?.value||defaultContentType(bodyType.value)
  const importedBody=structured?defaults.__body:(api.requestMethod==='GET'?{}:defaults)
  bodyRows.value=['FORM_DATA','URLENCODED'].includes(bodyType.value)?toRows(importedBody,'body'):[]
  requestBody.value=typeof importedBody==='string'?importedBody:JSON.stringify(importedBody||{},null,2)
  binaryName.value=''
  preOperations.value=Array.isArray(defaults.__preOperations)?JSON.parse(JSON.stringify(defaults.__preOperations)):[]
  postOperations.value=Array.isArray(defaults.__postOperations)?JSON.parse(JSON.stringify(defaults.__postOperations)):[]
  requestSettings.value={...defaultRequestSettings(),...(defaults.__settings||{})}
  requestMethodDraft.value=defaults.__method||api.requestMethod||'GET'
  requestUrlDraft.value=defaults.__url||api.requestUrl||''
  contractValidation.value={enabled:true,expectedStatus:'200',maxResponseTimeMs:0,expectedContentType:'',...(defaults.__contract||{})}
  authMode.value=api.authType||'NONE'
  authForm.value={username:'',password:'',headerName:api.authType==='API_KEY'?'X-API-Key':'Authorization',placement:'HEADER',prefix:['TOKEN','BEARER','JWT_BEARER','OAUTH2'].includes(api.authType)?'Bearer ':'',token:'',tokenUrl:'',grantType:'client_credentials',clientAuth:'BODY',clientId:'',clientSecret:'',refreshToken:'',scope:'',audience:'',tokenField:'access_token',akHeader:'X-Access-Key',accessKey:'',skHeader:'X-Secret-Key',secretKey:''}
  authDirty.value=false
  expandedOperation.value=null
  expandedPostOperation.value=null
  requestTab.value=requestMethodDraft.value==='GET'?'params':'body'
}
const selectApi=async api=>{
  selectedApi.value={...api}
  savedRequestFingerprint.value=''
  response.value=null
  const defaults=readJson(api.requestParams)
  requestCases.value=Array.isArray(defaults.__cases)?JSON.parse(JSON.stringify(defaults.__cases)):[]
  activeCaseId.value=''
  applyRequestConfig(defaults,api)
  await loadEnvironments(api.applicationId)
  if(defaults.__environmentId&&environments.value.some(item=>item.id===defaults.__environmentId)) environmentId.value=defaults.__environmentId
  markRequestSaved()
}
const handleSelectApi=async api=>{
  if(selectedApi.value?.id===api.id) return
  if(requestDirty.value){
    try{
      await ElMessageBox.confirm(`接口“${selectedApi.value.apiName}”存在未保存配置，切换后将丢失这些修改。`,'配置未保存',{confirmButtonText:'仍然切换',cancelButtonText:'继续编辑',type:'warning'})
    }catch{return}
  }
  await selectApi(api)
}
const loadApis=async()=>{
  apiLoading.value=true
  try{
    const data=await getApis({pageNum:1,pageSize:100})
    apis.value=data.list||[]
    if(selectedApi.value){
      const fresh=apis.value.find(item=>item.id===selectedApi.value.id)
      if(fresh) await selectApi(fresh)
    }
  }finally{apiLoading.value=false}
}
const reloadApis=async()=>{
  if(requestDirty.value){
    try{
      await ElMessageBox.confirm('当前接口存在未保存配置，刷新列表后将丢失这些修改。','配置未保存',{confirmButtonText:'仍然刷新',cancelButtonText:'继续编辑',type:'warning'})
    }catch{return}
  }
  await loadApis()
}
const loadEnvironments=async applicationId=>{
  if(!applicationId){environments.value=[];environmentId.value='';return}
  const previous=environmentId.value
  environments.value=await getApiEnvironments(applicationId)
  const selected=environments.value.find(item=>item.id===previous)
    ||environments.value.find(item=>item.defaultEnvironment===1)
    ||environments.value[0]
  environmentId.value=selected?.id||''
}
const buildRequestConfig=({runtime=false,includeCases=false}={})=>{
  let body={}
  if(bodyType.value==='JSON'){
    body=parseBodyJson(requestBody.value,null)
    if(body===null) throw new Error('JSON Body 格式不正确')
  }else if(['FORM_DATA','URLENCODED'].includes(bodyType.value)){
    body=Object.fromEntries(bodyRows.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),parseTypedValue(item)]))
  }else if(bodyType.value!=='NONE'){
    body=requestBody.value
  }
  const enabled=requestParams.value.filter(item=>item.enabled&&item.key.trim())
  const section=location=>Object.fromEntries(enabled.filter(item=>item.location===location).map(item=>[item.key.trim(),parseTypedValue(item)]))
  const headers=Object.fromEntries(requestHeaders.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),item.value]))
  const cookies=Object.fromEntries(requestCookies.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),item.value]))
  if(bodyType.value!=='NONE'&&!Object.keys(headers).some(name=>name.toLowerCase()==='content-type')) headers['Content-Type']=bodyContentType.value
  const result={__method:requestMethodDraft.value,__url:requestUrlDraft.value,__path:section('path'),__query:section('query'),__headers:headers,__cookies:cookies,__bodyType:bodyType.value,__contentType:bodyContentType.value,__body:body,__preOperations:JSON.parse(JSON.stringify(preOperations.value)),__postOperations:JSON.parse(JSON.stringify(postOperations.value)),__contract:{...contractValidation.value},__settings:{...requestSettings.value},__environmentId:environmentId.value}
  if(runtime){
    const activeEnvironment=currentEnvironment.value
    result.__environment=activeEnvironment?{id:activeEnvironment.id,baseUrl:activeEnvironment.baseUrl,variables:readJson(activeEnvironment.variables)}:{}
  }
  if(includeCases) result.__cases=JSON.parse(JSON.stringify(requestCases.value))
  return result
}
const structuredParams=()=>buildRequestConfig({runtime:true})
const tabCount=name=>{
  if(name==='params') return requestParams.value.filter(item=>item.key.trim()).length
  if(name==='headers') return requestHeaders.value.filter(item=>item.key.trim()).length
  if(name==='cookies') return requestCookies.value.filter(item=>item.key.trim()).length
  if(name==='body'){
    if(bodyType.value==='NONE') return 0
    if(['FORM_DATA','URLENCODED'].includes(bodyType.value)) return bodyRows.value.filter(item=>item.key.trim()).length
    if(bodyType.value==='JSON'){
      const value=parseBodyJson(requestBody.value,{})
      return value&&typeof value==='object'?Object.keys(value).length:1
    }
    return requestBody.value?1:0
  }
  if(name==='auth') return authMode.value!=='NONE'?1:0
  if(name==='pre') return 1+preOperations.value.filter(item=>item.enabled).length
  if(name==='post') return postOperations.value.filter(item=>item.enabled).length
  return 0
}
const sendRequest=async()=>{
  sending.value=true
  try{
    response.value=await callApi(selectedApi.value.id,structuredParams())
    responseTab.value='body'
    addOperationLog({module:'接口调试',feature:'发送请求',action:`调用平台接口：${selectedApi.value.apiName}（HTTP ${response.value.status}，${response.value.costTime}ms）`})
  }catch(error){ElMessage.error(error.message||'请求发送失败')}
  finally{sending.value=false}
}
const isDuplicateSkillSource=error=>Number(error?.response?.status||error?.status||error?.code)===409
const generateSkillFromRestResponse=async()=>{
  const executionId=response.value?.executionId
  if(!executionId) return
  try{
    const {value:name}=await ElMessageBox.prompt('请输入 Skill 名称','生成 Skill',{inputValue:`${selectedApi.value?.apiName||'REST 调试'} Skill`,inputPattern:/\S+/,inputErrorMessage:'Skill 名称不能为空'})
    const {value:description}=await ElMessageBox.prompt('请输入 Skill 描述','生成 Skill',{inputValue:`基于 ${selectedApi.value?.apiName||'REST'} 调试结果生成`,inputPattern:/\S+/,inputErrorMessage:'Skill 描述不能为空'})
    const payload={name:name.trim(),description:description.trim()}
    try{await generateSkillFromDebug(executionId,{...payload,replace:false})}
    catch(error){
      if(!isDuplicateSkillSource(error)) throw error
      await ElMessageBox.confirm('该调试结果已生成 Skill，是否覆盖？','生成 Skill',{type:'warning'})
      await generateSkillFromDebug(executionId,{...payload,replace:true})
    }
    ElMessage.success('Skill 已生成，正在打开 Skill 管理')
    router.push('/skills')
  }catch(error){if(error!=='cancel'&&error!=='close') ElMessage.error(error.message||'Skill 生成失败')}
}
const saveRequestConfig=async()=>{
  saving.value=true
  try{
    const requestParams=JSON.stringify(buildRequestConfig({includeCases:true}))
    const authType=authMode.value
    const authConfig=authDirty.value?JSON.stringify(buildAuthConfig()):authType==='NONE'?'{}':'******'
    await updateApi(selectedApi.value.id,{...selectedApi.value,requestMethod:requestMethodDraft.value,requestUrl:requestUrlDraft.value,authType,requestParams,authConfig})
    selectedApi.value.requestParams=requestParams
    selectedApi.value.requestMethod=requestMethodDraft.value
    selectedApi.value.requestUrl=requestUrlDraft.value
    selectedApi.value.authType=authType
    authDirty.value=false
    const target=apis.value.find(item=>item.id===selectedApi.value.id)
    if(target){
      target.requestParams=requestParams
      target.requestMethod=requestMethodDraft.value
      target.requestUrl=requestUrlDraft.value
      target.authType=authType
    }
    markRequestSaved()
    addOperationLog({module:'接口调试',feature:'保存请求配置',action:`保存接口 ${selectedApi.value.apiName} 的调试参数`})
    ElMessage.success('请求参数已保存')
  }catch(error){ElMessage.error(error.message||'保存失败')}
  finally{saving.value=false}
}
const selectBodyType=next=>{
  if(['FORM_DATA','URLENCODED'].includes(next)&&!bodyRows.value.length){
    bodyRows.value=toRows(readJson(requestBody.value),'body')
    if(!bodyRows.value.length) bodyRows.value=[blankBodyRow()]
  }
  if(next==='JSON'&&bodyRows.value.some(item=>item.key.trim())){
    requestBody.value=JSON.stringify(Object.fromEntries(bodyRows.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),parseTypedValue(item)])),null,2)
  }
  bodyType.value=next
  bodyContentType.value=defaultContentType(next)
}
const batchRows=section=>({
  params:requestParams.value,
  headers:requestHeaders.value,
  cookies:requestCookies.value,
  body:bodyRows.value
}[section]||[])
const openBatchEditor=section=>{
  batchSection.value=section
  batchText.value=batchRows(section).filter(item=>item.key.trim()).map(item=>`${item.key}: ${item.value}`).join('\n')
  batchDialog.value=true
}
const parseBatchLines=()=>batchText.value.split(/\r?\n/).map(line=>line.trim()).filter(line=>line&&!line.startsWith('#')).map(line=>{
  const colon=line.indexOf(':')
  const equal=line.indexOf('=')
  const separator=colon<0?equal:equal<0?colon:Math.min(colon,equal)
  if(separator<1) throw new Error(`无法识别：${line}`)
  return {key:line.slice(0,separator).trim(),value:line.slice(separator+1).trim()}
})
const applyBatchEditor=()=>{
  try{
    const rows=parseBatchLines()
    if(batchSection.value==='params') requestParams.value=rows.map(item=>({...blankParam(),...item}))
    else if(batchSection.value==='headers') requestHeaders.value=rows.map(item=>({...blankHeader(),...item}))
    else if(batchSection.value==='cookies') requestCookies.value=rows.map(item=>({...blankCookie(),...item}))
    else bodyRows.value=rows.map(item=>({...blankBodyRow(),...item}))
    batchDialog.value=false
    ElMessage.success(`已更新 ${rows.length} 个${batchTitle.value}`)
  }catch(error){ElMessage.error(error.message||'批量内容格式不正确')}
}
const autoGenerateBody=()=>{
  if(bodyType.value==='NONE'||bodyType.value==='BINARY'||bodyType.value==='MSGPACK') return ElMessage.info('当前 Body 类型不支持自动生成')
  if(['FORM_DATA','URLENCODED'].includes(bodyType.value)){
    const source=requestParams.value.filter(item=>item.enabled&&item.key.trim())
    bodyRows.value=(source.length?source:[{key:'example',value:'string',dataType:'String',description:'示例字段'}]).map(item=>({...blankBodyRow(),key:item.key,value:item.value||'string',dataType:item.dataType||'String',description:item.description||''}))
    return ElMessage.success('已根据接口参数生成 Body')
  }
  if(bodyType.value==='JSON'){
    const source=requestParams.value.filter(item=>item.enabled&&item.key.trim())
    const result=Object.fromEntries((source.length?source:[{key:'example',value:'string',dataType:'String'}]).map(item=>[item.key,parseTypedValue({...item,value:item.value||'string'})]))
    requestBody.value=JSON.stringify(result,null,2)
  }else if(bodyType.value==='XML') requestBody.value='<request>\n  <example>string</example>\n</request>'
  else if(bodyType.value==='GRAPHQL') requestBody.value='query Example {\n  __typename\n}'
  else requestBody.value='示例请求内容'
  ElMessage.success('已生成示例 Body')
}
const replaceFirstEmptyString=(value,token)=>{
  if(!value||typeof value!=='object') return false
  for(const key of Object.keys(value)){
    if(value[key]===''){value[key]=token;return true}
    if(typeof value[key]==='object'&&replaceFirstEmptyString(value[key],token)) return true
  }
  return false
}
const insertBodyDynamicValue=token=>{
  if(['FORM_DATA','URLENCODED'].includes(bodyType.value)){
    bodyRows.value.push({...blankBodyRow(),key:'dynamicValue',value:token})
  }else if(bodyType.value==='JSON'){
    const value=parseBodyJson(requestBody.value,{})
    if(!replaceFirstEmptyString(value,token)) value.dynamicValue=token
    requestBody.value=JSON.stringify(value,null,2)
  }else{
    requestBody.value=`${requestBody.value||''}${requestBody.value?'\n':''}${token}`
  }
}
const formatRequestBody=()=>{
  if(bodyType.value==='JSON'){
    const value=parseBodyJson(requestBody.value,null)
    if(value===null) return ElMessage.error('JSON Body 格式不正确，无法格式化')
    requestBody.value=JSON.stringify(value,null,2)
    return ElMessage.success('JSON 已格式化')
  }
  if(bodyType.value==='XML'){
    requestBody.value=requestBody.value.replace(/>\s*</g,'><').replace(/(>)(<)(\/*)/g,'$1\n$2$3')
    return ElMessage.success('XML 已基础格式化')
  }
  ElMessage.info('当前 Body 类型无需格式化')
}
const shellQuote=value=>`'${String(value).replace(/'/g,`'\\''`)}'`
const requestUrlWithParams=()=>{
  let url=requestUrlDraft.value
  const pathItems=requestParams.value.filter(item=>item.enabled&&item.location==='path'&&item.key.trim())
  pathItems.forEach(item=>{url=url.replace(`{${item.key.trim()}}`,encodeURIComponent(item.value))})
  const query=requestParams.value.filter(item=>item.enabled&&item.location==='query'&&item.key.trim()).map(item=>`${encodeURIComponent(item.key.trim())}=${encodeURIComponent(item.value)}`).join('&')
  return `${url}${query?(url.includes('?')?'&':'?')+query:''}`
}
const buildCurlCommand=()=>{
  const parts=['curl',`--request ${requestMethodDraft.value}`,shellQuote(requestUrlWithParams())]
  const headers=requestHeaders.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),item.value])
  if(bodyType.value!=='NONE'&&!headers.some(([name])=>name.toLowerCase()==='content-type')) headers.push(['Content-Type',bodyContentType.value])
  if(requestCookies.value.some(item=>item.enabled&&item.key.trim())) headers.push(['Cookie',requestCookies.value.filter(item=>item.enabled&&item.key.trim()).map(item=>`${item.key.trim()}=${item.value}`).join('; ')])
  if(authMode.value==='BASIC'&&authDirty.value&&authForm.value.username) parts.push(`--user ${shellQuote(`${authForm.value.username}:${authForm.value.password||''}`)}`)
  else if(['TOKEN','JWT_BEARER','OAUTH2'].includes(authMode.value)){
    const value=authDirty.value?`${authForm.value.prefix||'Bearer '}${authForm.value.token||''}`:'Bearer {{ACCESS_TOKEN}}'
    headers.push([authForm.value.headerName||'Authorization',value])
  }else if(authMode.value==='API_KEY'){
    const value=authDirty.value?authForm.value.token:'{{API_KEY}}'
    if((authForm.value.placement||'HEADER')==='HEADER') headers.push([authForm.value.headerName||'X-API-Key',value])
  }
  headers.forEach(([name,value])=>parts.push(`--header ${shellQuote(`${name}: ${value}`)}`))
  if(bodyType.value==='JSON') parts.push(`--data-raw ${shellQuote(requestBody.value)}`)
  else if(bodyType.value==='URLENCODED') parts.push(`--data ${shellQuote(bodyRows.value.filter(item=>item.enabled&&item.key.trim()).map(item=>`${encodeURIComponent(item.key.trim())}=${encodeURIComponent(item.value)}`).join('&'))}`)
  else if(bodyType.value==='FORM_DATA') bodyRows.value.filter(item=>item.enabled&&item.key.trim()).forEach(item=>parts.push(`--form ${shellQuote(`${item.key.trim()}=${item.value}`)}`))
  else if(!['NONE','BINARY','MSGPACK'].includes(bodyType.value)&&requestBody.value) parts.push(`--data-raw ${shellQuote(requestBody.value)}`)
  if(!requestSettings.value.sslVerify) parts.push('--insecure')
  if(requestSettings.value.followRedirects) parts.push('--location')
  return parts.join(' \\\n  ')
}
const copyCurl=async()=>{
  const command=buildCurlCommand()
  try{
    if(navigator.clipboard?.writeText) await navigator.clipboard.writeText(command)
    else{
      const textarea=document.createElement('textarea')
      textarea.value=command
      textarea.style.position='fixed'
      textarea.style.opacity='0'
      document.body.appendChild(textarea)
      textarea.select()
      document.execCommand('copy')
      textarea.remove()
    }
    ElMessage.success('cURL 已复制')
  }catch{ElMessage.error('复制失败，请使用导入窗口手动复制')}
}
const curlTokens=text=>{
  const cleaned=text.replace(/\\\r?\n/g,' ')
  const tokens=[]
  const pattern=/"((?:\\.|[^"\\])*)"|'([^']*)'|([^\s]+)/g
  let match
  while((match=pattern.exec(cleaned))){
    if(match[1]!==undefined) tokens.push(match[1].replace(/\\"/g,'"').replace(/\\\\/g,'\\'))
    else tokens.push(match[2]!==undefined?match[2]:match[3])
  }
  return tokens
}
const splitPair=(text,separator=':')=>{
  const index=text.indexOf(separator)
  return index<1?[text.trim(),'']:[text.slice(0,index).trim(),text.slice(index+separator.length).trim()]
}
const applyCurlImport=()=>{
  try{
    const tokens=curlTokens(curlText.value)
    if(!tokens.length||tokens[0].toLowerCase()!=='curl') throw new Error('请输入完整的 cURL 命令')
    let method='',url='',data='',formMode=false,explicitContentType='',basicAuth=''
    const headers=[],cookies=[]
    bodyRows.value=[]
    authDirty.value=false
    for(let index=1;index<tokens.length;index++){
      const token=tokens[index]
      const next=()=>{if(index+1>=tokens.length) throw new Error(`参数 ${token} 缺少值`);return tokens[++index]}
      if(token==='-X'||token==='--request') method=next().toUpperCase()
      else if(token.startsWith('-X')&&token.length>2) method=token.slice(2).toUpperCase()
      else if(token==='-H'||token==='--header'){
        const [key,value]=splitPair(next())
        if(key.toLowerCase()==='content-type') explicitContentType=value
        else if(key.toLowerCase()==='cookie') value.split(';').map(item=>splitPair(item,'=')).filter(([key])=>key).forEach(([key,value])=>cookies.push({...blankCookie(),key,value}))
        else if(key.toLowerCase()==='authorization'&&/^bearer\s+/i.test(value)){
          authMode.value='TOKEN'
          authForm.value={...authForm.value,headerName:key,prefix:'Bearer ',token:value.replace(/^bearer\s+/i,'')}
          authDirty.value=true
        }else headers.push({...blankHeader(),key,value})
      }else if(token==='-b'||token==='--cookie'){
        next().split(';').map(item=>splitPair(item,'=')).filter(([key])=>key).forEach(([key,value])=>cookies.push({...blankCookie(),key,value}))
      }else if(token==='-u'||token==='--user') basicAuth=next()
      else if(['-d','--data','--data-raw','--data-binary','--data-urlencode'].includes(token)) data=next()
      else if(token==='-F'||token==='--form'){
        const [key,value]=splitPair(next(),'=')
        bodyRows.value.push({...blankBodyRow(),key,value})
        formMode=true
      }else if(token==='--url') url=next()
      else if(token==='--location'||token==='-L') requestSettings.value.followRedirects=true
      else if(token==='--insecure'||token==='-k') requestSettings.value.sslVerify=false
      else if(!token.startsWith('-')) url=token
    }
    if(!url) throw new Error('cURL 中没有可识别的请求地址')
    const queryIndex=url.indexOf('?')
    const queryText=queryIndex>=0?url.slice(queryIndex+1):''
    requestUrlDraft.value=queryIndex>=0?url.slice(0,queryIndex):url
    requestParams.value=Array.from(new URLSearchParams(queryText).entries()).map(([key,value])=>({...blankParam(),key,value}))
    requestHeaders.value=headers
    requestCookies.value=cookies
    if(basicAuth){
      const [username,password]=splitPair(basicAuth,':')
      authMode.value='BASIC'
      authForm.value={...authForm.value,username,password}
      authDirty.value=true
    }else if(!authDirty.value){
      authMode.value='NONE'
      authForm.value={}
    }
    if(formMode){
      bodyType.value='FORM_DATA'
      bodyContentType.value='multipart/form-data'
    }else if(data){
      if(explicitContentType.includes('json')||parseBodyJson(data,null)!==null){
        bodyType.value='JSON'
        bodyContentType.value=explicitContentType||'application/json'
        requestBody.value=JSON.stringify(JSON.parse(data),null,2)
      }else if(explicitContentType.includes('x-www-form-urlencoded')){
        bodyType.value='URLENCODED'
        bodyContentType.value=explicitContentType
        bodyRows.value=Array.from(new URLSearchParams(data).entries()).map(([key,value])=>({...blankBodyRow(),key,value}))
      }else{
        bodyType.value='TEXT'
        bodyContentType.value=explicitContentType||'text/plain'
        requestBody.value=data
      }
    }else{
      bodyType.value='NONE'
      bodyRows.value=[]
      requestBody.value=''
    }
    requestMethodDraft.value=method||(data||formMode?'POST':'GET')
    curlImportDialog.value=false
    response.value=null
    ElMessage.success('cURL 已解析并载入当前请求')
  }catch(error){ElMessage.error(error.message||'cURL 解析失败')}
}
const resetCurrentRequest=()=>{
  applyRequestConfig(readJson(selectedApi.value.requestParams),selectedApi.value)
  response.value=null
  ElMessage.success('当前请求已重置')
}
const handleMoreCommand=command=>{
  if(command==='IMPORT_CURL'){
    curlText.value=''
    curlImportDialog.value=true
  }else if(command==='COPY_CURL') copyCurl()
  else if(command==='RESET') resetCurrentRequest()
}
const handleBinaryFile=async file=>{
  if(!file.raw||file.raw.size>10*1024*1024) return ElMessage.error('二进制文件不能为空且不能超过 10 MB')
  const bytes=new Uint8Array(await file.raw.arrayBuffer())
  let binary=''
  for(let offset=0;offset<bytes.length;offset+=8192) binary+=String.fromCharCode(...bytes.subarray(offset,offset+8192))
  requestBody.value=btoa(binary)
  binaryName.value=file.name
}
const buildAuthConfig=()=>{
  if(authMode.value==='NONE'||authMode.value==='INHERIT') return {}
  if(authMode.value==='BASIC'){
    if(!authForm.value.username||!authForm.value.password) throw new Error('Basic Auth 用户名和密码不能为空')
    return {username:authForm.value.username,password:authForm.value.password}
  }
  if(['TOKEN','BEARER','JWT_BEARER','API_KEY'].includes(authMode.value)){
    if(!authForm.value.headerName||!authForm.value.token) throw new Error('Token/Header 不能为空')
    if(authMode.value==='API_KEY') return {name:authForm.value.headerName,headerName:authForm.value.headerName,placement:authForm.value.placement||'HEADER',token:authForm.value.token}
    return {headerName:authForm.value.headerName,prefix:authForm.value.prefix||'Bearer ',token:authForm.value.token}
  }
  if(authMode.value==='OAUTH2'){
    if(!authForm.value.token&&!authForm.value.tokenUrl) throw new Error('请填写已有 Access Token 或 Token URL')
    if(!authForm.value.token&&(!authForm.value.clientId||!authForm.value.clientSecret)) throw new Error('自动获取 Token 时 Client ID 和 Client Secret 不能为空')
    if(!authForm.value.token&&authForm.value.grantType==='password'&&(!authForm.value.username||!authForm.value.password)) throw new Error('Password 模式的用户名和密码不能为空')
    if(!authForm.value.token&&authForm.value.grantType==='refresh_token'&&!authForm.value.refreshToken) throw new Error('Refresh Token 不能为空')
    return {headerName:authForm.value.headerName||'Authorization',prefix:'Bearer ',token:authForm.value.token,tokenUrl:authForm.value.tokenUrl,grantType:authForm.value.grantType||'client_credentials',clientAuth:authForm.value.clientAuth||'BODY',clientId:authForm.value.clientId,clientSecret:authForm.value.clientSecret,username:authForm.value.username,password:authForm.value.password,refreshToken:authForm.value.refreshToken,scope:authForm.value.scope,audience:authForm.value.audience,tokenField:authForm.value.tokenField||'access_token'}
  }
  if(!authForm.value.accessKey||!authForm.value.secretKey) throw new Error('Access Key 和 Secret Key 不能为空')
  return {akHeader:authForm.value.akHeader||'X-Access-Key',accessKey:authForm.value.accessKey,skHeader:authForm.value.skHeader||'X-Secret-Key',secretKey:authForm.value.secretKey}
}
const operationName=type=>({DATABASE:'数据库操作',SCRIPT:'脚本',SCRIPT_LIBRARY:'脚本库',WAIT:'等待时间',IMPORT_API:'从其它接口导入',ASSERT:'断言',EXTRACT:'提取变量'}[type]||type)
const addPreOperation=type=>{
  const operation={id:globalThis.crypto?.randomUUID?.()||`${Date.now()}-${Math.random()}`,type,enabled:true,delayMs:500,content:'',jdbcUrl:'',username:'',password:'',variablePrefix:'',library:'',sourceApiId:''}
  preOperations.value.push(operation)
  expandedOperation.value=operation.id
}
const addPostOperation=type=>{
  const operation={id:globalThis.crypto?.randomUUID?.()||`${Date.now()}-${Math.random()}`,type,enabled:true,source:'STATUS',operator:'EQUALS',expression:'',expected:'200',variableName:'',delayMs:500,content:'',jdbcUrl:'',username:'',password:'',variablePrefix:''}
  postOperations.value.push(operation)
  expandedPostOperation.value=operation.id
}
const openEnvironmentManager=()=>{
  const current=currentEnvironment.value||environments.value[0]
  if(current) editEnvironment(current)
  else newEnvironment()
  environmentDialog.value=true
}
const editEnvironment=item=>{
  editingEnvironment.value=JSON.parse(JSON.stringify(item))
  environmentVariables.value=Object.entries(readJson(item.variables)).filter(([key])=>!key.startsWith('__globalCookie')).map(([key,value])=>({key,value:displayValue(value)}))
}
const newEnvironment=()=>{
  editingEnvironment.value={applicationId:selectedApi.value?.applicationId,environmentName:'新环境',environmentCode:`ENV_${Date.now()}`,baseUrl:'',variables:'{}',defaultEnvironment:0,status:1}
  environmentVariables.value=[]
}
const saveEnvironment=async()=>{
  environmentSaving.value=true
  try{
    const existing=readJson(editingEnvironment.value.variables)
    const variables=Object.fromEntries(Object.entries(existing).filter(([key])=>key.startsWith('__globalCookie')))
    Object.assign(variables,Object.fromEntries(environmentVariables.value.filter(item=>item.key.trim()).map(item=>[item.key.trim(),item.value])))
    const payload={...editingEnvironment.value,applicationId:selectedApi.value.applicationId,variables:JSON.stringify(variables)}
    const savedId=payload.id?(await updateApiEnvironment(payload.id,payload),payload.id):await createApiEnvironment(payload)
    await loadEnvironments(selectedApi.value.applicationId)
    environmentId.value=savedId
    environmentDialog.value=false
    ElMessage.success('环境配置已保存')
  }finally{environmentSaving.value=false}
}
const openGlobalCookieManager=()=>{
  const environment=currentEnvironment.value
  if(!environment) return ElMessage.warning('请先创建并选择一个调试环境')
  const variables=readJson(environment.variables)
  const cookies=variables.__globalCookies&&typeof variables.__globalCookies==='object'?variables.__globalCookies:{}
  const domains=variables.__globalCookieDomains&&typeof variables.__globalCookieDomains==='object'?variables.__globalCookieDomains:{}
  globalCookiesEnabled.value=Boolean(variables.__globalCookiesEnabled)
  globalCookies.value=Object.entries(cookies).map(([key,value])=>({enabled:true,key,value:displayValue(value),domain:domains[key]||''}))
  cookieManagerDialog.value=true
}
const saveGlobalCookies=async()=>{
  const environment=currentEnvironment.value
  if(!environment) return ElMessage.warning('请先选择调试环境')
  environmentSaving.value=true
  try{
    const variables=readJson(environment.variables)
    variables.__globalCookiesEnabled=globalCookiesEnabled.value
    variables.__globalCookies=Object.fromEntries(globalCookies.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),item.value]))
    variables.__globalCookieDomains=Object.fromEntries(globalCookies.value.filter(item=>item.enabled&&item.key.trim()&&item.domain.trim()).map(item=>[item.key.trim(),item.domain.trim()]))
    await updateApiEnvironment(environment.id,{...environment,variables:JSON.stringify(variables)})
    const selectedId=environment.id
    await loadEnvironments(selectedApi.value.applicationId)
    environmentId.value=selectedId
    cookieManagerDialog.value=false
    ElMessage.success('全局 Cookie 已保存')
  }catch(error){ElMessage.error(error.message||'保存 Cookie 失败')}
  finally{environmentSaving.value=false}
}
const removeEnvironment=async()=>{
  await ElMessageBox.confirm(`确定删除环境“${editingEnvironment.value.environmentName}”吗？`,'删除环境',{type:'warning'})
  await deleteApiEnvironment(editingEnvironment.value.id)
  await loadEnvironments(selectedApi.value.applicationId)
  environmentDialog.value=false
  ElMessage.success('环境已删除')
}
const openHistory=async()=>{
  historyDrawer.value=true
  historyLoading.value=true
  try{
    const data=await getApiLogs({pageNum:1,pageSize:500,apiId:selectedApi.value.id})
    historyItems.value=data.list||[]
  }finally{historyLoading.value=false}
}
const restoreHistory=item=>{
  const config=readJson(item.requestParam,null)
  if(!config) return ElMessage.error('历史请求参数无法解析')
  applyRequestConfig(config)
  if(config.__environmentId&&environments.value.some(environment=>environment.id===config.__environmentId)) environmentId.value=config.__environmentId
  response.value=null
  historyDrawer.value=false
  ElMessage.success('已载入历史请求，可修改后重新发送')
}
const persistCases=async message=>{
  saving.value=true
  try{
    const requestParams=JSON.stringify(buildRequestConfig({includeCases:true}))
    await updateApi(selectedApi.value.id,{...selectedApi.value,requestParams,authConfig:'******'})
    selectedApi.value.requestParams=requestParams
    const target=apis.value.find(item=>item.id===selectedApi.value.id)
    if(target) target.requestParams=requestParams
    markRequestSaved()
    if(message) ElMessage.success(message)
  }finally{saving.value=false}
}
const createRequestCase=async()=>{
  const {value}=await ElMessageBox.prompt('请输入用例名称','保存接口用例',{inputValue:`${selectedApi.value.apiName} - 用例 ${requestCases.value.length+1}`,inputPattern:/\S+/,inputErrorMessage:'用例名称不能为空'})
  const item={id:globalThis.crypto?.randomUUID?.()||`${Date.now()}-${Math.random()}`,name:value.trim(),updatedAt:new Date().toISOString(),config:buildRequestConfig()}
  requestCases.value.unshift(item)
  activeCaseId.value=item.id
  await persistCases('接口用例已保存')
}
const applyRequestCase=item=>{
  applyRequestConfig(JSON.parse(JSON.stringify(item.config||{})))
  if(item.config?.__environmentId&&environments.value.some(environment=>environment.id===item.config.__environmentId)) environmentId.value=item.config.__environmentId
  activeCaseId.value=item.id
  response.value=null
  caseDrawer.value=false
  ElMessage.success(`已载入用例：${item.name}`)
}
const overwriteRequestCase=async item=>{
  await ElMessageBox.confirm(`使用当前请求配置覆盖用例“${item.name}”吗？`,'覆盖用例',{type:'warning'})
  item.config=buildRequestConfig()
  item.updatedAt=new Date().toISOString()
  activeCaseId.value=item.id
  await persistCases('接口用例已覆盖')
}
const deleteRequestCase=async item=>{
  await ElMessageBox.confirm(`确定删除用例“${item.name}”吗？`,'删除用例',{type:'warning'})
  requestCases.value=requestCases.value.filter(target=>target.id!==item.id)
  if(activeCaseId.value===item.id) activeCaseId.value=''
  await persistCases('接口用例已删除')
}
const stopWebSocketPolling=()=>{
  if(wsPollTimer){clearInterval(wsPollTimer);wsPollTimer=null}
}
const pollWebSocketMessages=async()=>{
  if(!wsSessionId.value) return
  try{
    const after=wsMessages.value.reduce((max,item)=>Math.max(max,Number(item.id)||0),0)
    const data=await getDebugWebSocketMessages(wsSessionId.value,after)
    if(Array.isArray(data.messages)&&data.messages.length) wsMessages.value.push(...data.messages)
    wsStatus.value=data.status||wsStatus.value
    if(wsStatus.value!=='CONNECTED') stopWebSocketPolling()
  }catch{
    wsStatus.value='DISCONNECTED'
    stopWebSocketPolling()
  }
}
const switchDebugProtocol=async protocol=>{
  if(protocol===debugProtocol.value) return
  if(debugProtocol.value==='WEBSOCKET'&&wsSessionId.value) await disconnectWebSocketSession()
  debugProtocol.value=protocol
}
const connectWebSocketSession=async()=>{
  if(!/^wss?:\/\//i.test(wsUrl.value.trim())) return ElMessage.warning('请输入以 ws:// 或 wss:// 开头的地址')
  wsConnecting.value=true
  try{
    const headers=Object.fromEntries(wsHeaders.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),item.value]))
    const data=await connectDebugWebSocket({url:wsUrl.value.trim(),headers})
    wsSessionId.value=data.sessionId
    wsStatus.value=data.status||'CONNECTED'
    wsMessages.value=[]
    await pollWebSocketMessages()
    stopWebSocketPolling()
    wsPollTimer=setInterval(pollWebSocketMessages,1000)
    ElMessage.success('WebSocket 已连接')
  }catch(error){wsStatus.value='DISCONNECTED';ElMessage.error(error.message||'WebSocket 连接失败')}
  finally{wsConnecting.value=false}
}
const disconnectWebSocketSession=async()=>{
  stopWebSocketPolling()
  const sessionId=wsSessionId.value
  wsSessionId.value=''
  wsStatus.value='DISCONNECTED'
  if(sessionId){
    try{await closeDebugWebSocket(sessionId)}catch{/* 会话可能已由服务端关闭 */}
  }
}
const sendWebSocketMessage=async()=>{
  if(!wsSessionId.value||!wsMessage.value) return
  wsSending.value=true
  try{
    await sendDebugWebSocket(wsSessionId.value,{type:wsMessageType.value,content:wsMessage.value})
    wsMessage.value=''
    await pollWebSocketMessages()
  }catch(error){ElMessage.error(error.message||'WebSocket 消息发送失败')}
  finally{wsSending.value=false}
}
const invokeGrpcRequest=async()=>{
  if(!grpcForm.value.target.trim()||!grpcForm.value.method.trim()) return ElMessage.warning('请填写 gRPC 目标地址和完整方法')
  let body
  try{body=JSON.parse(grpcForm.value.body||'{}')}catch{return ElMessage.error('gRPC 请求消息必须是合法 JSON')}
  grpcInvoking.value=true
  grpcResponse.value=null
  try{
    const metadata=Object.fromEntries(grpcMetadata.value.filter(item=>item.enabled&&item.key.trim()).map(item=>[item.key.trim(),item.value]))
    grpcResponse.value=await invokeDebugGrpc({...grpcForm.value,target:grpcForm.value.target.trim(),method:grpcForm.value.method.trim(),body,metadata})
    ElMessage.success('gRPC 调用完成')
  }catch(error){ElMessage.error(error.message||'gRPC 调用失败')}
  finally{grpcInvoking.value=false}
}
const prettyLogParams=text=>{try{return JSON.stringify(JSON.parse(text||'{}'),null,2)}catch{return text||''}}
const formatDate=value=>value?String(value).replace('T',' '):''
const showTip=message=>ElMessage.info(message)
onMounted(loadApis)
onBeforeUnmount(()=>{
  stopWebSocketPolling()
  if(wsSessionId.value) closeDebugWebSocket(wsSessionId.value).catch(()=>{})
})
</script>

<style scoped lang="scss">
.debug-page{height:calc(100vh - 110px);min-height:720px}.studio-shell{height:100%;display:grid;grid-template-columns:270px minmax(0,1fr);overflow:hidden;border:1px solid #e5e6ec;border-radius:10px;background:#fff;box-shadow:0 6px 22px rgba(36,39,52,.04)}.api-browser{display:flex;min-width:0;flex-direction:column;padding:14px;border-right:1px solid #e9eaf0;background:#fbfbfd}.browser-title{display:flex;align-items:center;justify-content:space-between;margin-bottom:12px}.browser-title>div{display:flex;flex-direction:column;gap:3px}.browser-title strong{font-size:12px}.browser-title small{color:#a1a4ad;font:7px Inter;letter-spacing:.1em}.api-filter{display:flex;gap:5px;padding:9px 0}.api-filter button{padding:5px 10px;border:0;border-radius:5px;color:#858995;background:#f1f2f5;font-size:8px;cursor:pointer}.api-filter button.active{color:#7657e8;background:#eee9ff}.api-items{flex:1;overflow:auto}.api-items>button{width:100%;display:grid;grid-template-columns:43px minmax(0,1fr) 8px;align-items:center;gap:7px;padding:11px 8px;border:0;border-bottom:1px solid #ececf1;color:#454955;background:transparent;text-align:left;cursor:pointer}.api-items>button:hover{background:#f6f4ff}.api-items>button.active{background:#ece8ff}.api-items>button.disabled{opacity:.5}.api-items p{min-width:0;display:flex;flex-direction:column;gap:4px;margin:0}.api-items p strong,.api-items p small{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.api-items p strong{font-size:10px}.api-items p small{color:#999da8;font-size:7px}.unsaved-indicator{width:7px;height:7px;display:inline-block;flex:none;border-radius:50%;background:#875eea;box-shadow:0 0 0 2px #eee8ff}
.method-label,.method-text{font:600 8px monospace}.GET{color:#16a66a}.POST{color:#e28b2d}.PUT,.PATCH{color:#5f65de}.DELETE{color:#e25d68}.api-studio{min-width:0;display:flex;flex-direction:column;background:#fff}.interface-tabs{height:52px;display:flex;align-items:center;padding:0 14px;border-bottom:1px solid #ececf1}.opened-tab{height:52px;display:flex;align-items:center;gap:6px;padding:0 5px;position:relative}.opened-tab::before{content:"";position:absolute;top:0;left:0;right:0;height:2px;background:#8a63ee}.opened-tab b{font-size:11px;font-weight:600}.icon-button,.menu-button{height:32px;min-width:34px;margin-left:9px;border:0;border-radius:6px;color:#646978;background:transparent;font-size:18px;cursor:pointer}.icon-button:hover,.menu-button:hover{background:#f4f3fa}.top-spacer{flex:1}.environment-select{width:160px}.menu-button{margin-left:0;border:1px solid #e4e5eb;border-radius:0 6px 6px 0;font-size:13px}.mode-tabs{height:62px;display:flex;align-items:flex-end;gap:4px;padding:0 24px 12px;border-bottom:1px solid #ececf1}.mode-tabs button{padding:9px 13px;border:0;border-radius:8px;color:#666b79;background:transparent;cursor:pointer}.mode-tabs button.active{color:#825be9;background:#efeaff}.mode-tabs button sup{min-width:15px;display:inline-grid;place-items:center;margin-left:4px;padding:1px 4px;border-radius:8px;color:#268f67;background:#eaf8f2;font-size:7px}.mode-tabs span{width:1px;height:18px;margin:0 9px;background:#ececf1}.mode-tabs small{align-self:center;margin-top:12px;color:#afb2bb}
.request-section{display:flex;min-height:340px;flex:1 1 52%;flex-direction:column}.request-bar{display:grid;grid-template-columns:82px 36px minmax(0,1fr) 110px 76px;gap:8px;padding:14px 24px;border-bottom:1px solid #ededf2}.method-picker{width:82px;font:600 10px monospace}.method-picker :deep(.el-select__wrapper){min-height:32px;border:0;background:#e8f8ef;box-shadow:none}.method-picker.POST :deep(.el-select__wrapper){background:#fff3e8}.method-picker.PUT :deep(.el-select__wrapper),.method-picker.PATCH :deep(.el-select__wrapper){background:#eef0ff}.method-picker.DELETE :deep(.el-select__wrapper){background:#fff0f2}.link-mark{display:grid;place-items:center;border-radius:5px;color:#9398a5;background:#f4f5f7}.send-button{--el-button-bg-color:#8d62e9;--el-button-border-color:#8d62e9;--el-button-hover-bg-color:#7c53df;--el-button-hover-border-color:#7c53df;font-weight:600}.save-button{font-weight:600}.request-nav{height:48px;display:flex;align-items:flex-end;gap:8px;padding:0 24px;border-bottom:1px solid #ededf2}.request-nav button{height:48px;padding:0 8px;border:0;border-bottom:2px solid transparent;color:#606575;background:transparent;cursor:pointer;white-space:nowrap}.request-nav button.active{color:#845ce9;border-bottom-color:#845ce9}.request-nav sup{min-width:15px;display:inline-grid;place-items:center;margin-left:4px;padding:1px 4px;border-radius:8px;color:#268f67;background:#eaf8f2;font-size:7px}.request-editor{height:245px;overflow:auto;padding:15px 24px}.request-editor h3{margin:0 0 11px;color:#40444f;font-size:11px}.param-head,.param-row{display:grid;grid-template-columns:34px minmax(100px,1fr) minmax(130px,1.35fr) 90px 85px minmax(110px,1fr) 30px;align-items:center;gap:7px}.param-head{height:34px;color:#777c89;border-bottom:1px solid #e8e9ee;font-size:8px}.param-row{padding:5px 0;border-bottom:1px solid #f0f0f3}.header-head,.header-row{display:grid;grid-template-columns:34px minmax(140px,1fr) minmax(180px,1.5fr) minmax(140px,1fr) 30px;align-items:center;gap:7px}.header-head{height:34px;color:#777c89;border-bottom:1px solid #e8e9ee;font-size:8px}.header-row{padding:5px 0;border-bottom:1px solid #f0f0f3}.body-type-nav{display:flex;align-items:center;gap:9px;margin:-5px 0 12px}.body-type-nav button{padding:5px 8px;border:0;border-radius:14px;color:#3e4350;background:transparent;font-size:9px;cursor:pointer}.body-type-nav button.active{color:#fff;background:#318af5}.body-type-nav i{margin-left:auto;color:#20ad72}.body-empty{height:124px;display:grid;place-items:center;border:1px solid #e9eaf0;border-radius:8px;color:#c0c3cb}.body-head,.body-row{display:grid;grid-template-columns:34px minmax(120px,1fr) minmax(150px,1.4fr) 90px minmax(120px,1fr) 30px;align-items:center;gap:7px}.body-head{height:34px;color:#777c89;border-bottom:1px solid #e8e9ee;font-size:8px}.body-row{padding:5px 0;border-bottom:1px solid #f0f0f3}.add-row{padding:9px 48px;border:0;color:#b2b5bd;background:transparent;cursor:pointer}.add-row:hover{color:#835ce9}.auth-card{display:flex;align-items:center;gap:14px;padding:18px;border:1px solid #e8e9ef;border-radius:8px;background:#fafaff}.auth-card>span{width:38px;height:38px;display:grid;place-items:center;border-radius:9px;color:#7657e8;background:#ece8ff}.auth-card>div{flex:1}.auth-card p{margin:5px 0 0;color:#9296a2;font-size:8px}.request-settings{display:flex;max-width:520px;flex-direction:column}.setting-row{min-height:58px;display:grid;grid-template-columns:200px 34px minmax(120px,1fr);align-items:center;gap:9px;color:#282d38}.setting-row>span{font-size:10px}.setting-row>span i{width:14px;height:14px;display:inline-grid;place-items:center;margin-left:4px;border:1px solid #c9ccd5;border-radius:50%;color:#adb0b9;font-size:8px;font-style:normal}.setting-row>button{justify-self:start;border:0;color:#8a60e9;background:transparent;font-size:10px;cursor:pointer}.setting-row .el-select{width:155px}
.cookie-head,.cookie-row{display:grid;grid-template-columns:34px minmax(150px,1fr) minmax(190px,1.4fr) minmax(130px,1fr) 30px;align-items:center;gap:7px}.cookie-head{height:34px;color:#777c89;border-bottom:1px solid #e8e9ee;font-size:8px}.cookie-row{padding:5px 0;border-bottom:1px solid #f0f0f3}.auth-editor{display:grid;max-width:720px;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.auth-editor label{display:flex;flex-direction:column;gap:6px;color:#555b68;font-size:9px}.auth-editor .auth-token,.auth-hint{grid-column:1/-1}.auth-hint{display:flex;align-items:center;gap:7px;padding:10px 12px;border-radius:7px;color:#6f5ec9;background:#f7f4ff;font-size:8px}
.add-operation{width:100%;height:48px;border:1px dashed #e2e0ea;border-radius:9px;color:#8b63ec;background:#fff;font-size:11px;cursor:pointer}.add-operation:hover{border-color:#a888f0;background:#fbf9ff}.operation-list{display:flex;flex-direction:column;gap:8px;margin-top:8px}.operation-wrap{border:1px solid #ececf1;border-radius:9px;overflow:hidden}.operation-card{min-height:48px;display:grid;grid-template-columns:20px minmax(0,1fr) auto auto 24px 18px;align-items:center;gap:8px;padding:0 13px;color:#303542;background:#fff;cursor:pointer}.operation-card.builtin{grid-template-columns:20px minmax(0,1fr) auto 18px;border:1px solid #ececf1;border-radius:9px}.operation-card:hover{background:#fcfbff}.operation-card .drag-mark{color:#a9adb8;letter-spacing:-2px}.operation-card strong{font-size:10px;font-weight:500}.operation-card em{padding:2px 6px;border-radius:10px;color:#7a7e8a;background:#f3f4f7;font-size:8px;font-style:normal}.operation-card>b{color:#343945;font-size:16px;font-weight:400;text-align:center}.operation-card>button{border:0;color:#b1b4bc;background:transparent;font-size:15px;cursor:pointer}.operation-card>button:hover{color:#ef5b68}.operation-config{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px;padding:13px 16px;border-top:1px solid #eeedf3;background:#fafaff}.operation-config label{display:flex;flex-direction:column;gap:7px;color:#555b68;font-size:9px}.operation-config label:has(textarea){grid-column:1/-1}.operation-config small{grid-column:1/-1;color:#969aa6;font-size:8px}
.split-handle{height:8px;display:grid;place-items:center;color:#a8abb5;border-top:3px solid #f2f3f6;border-bottom:1px solid #e9eaf0;font-size:8px;cursor:row-resize}.response-section{min-height:240px;display:flex;flex:1 1 48%;flex-direction:column;padding:0 24px 18px}.response-section>header{height:54px;display:flex;align-items:center;justify-content:space-between}.response-section>header strong{font-size:12px}.response-section>header div{display:flex;align-items:center;gap:13px;color:#7f8491;font:9px monospace}.response-section>header span{color:#d65c68}.response-section>header span.ok{color:#269b6e}.response-section>header b{font-weight:500}.history-button{padding:5px 9px;border:1px solid #e5e6ec;border-radius:5px;color:#696e7b;background:#fff;font:9px sans-serif;cursor:pointer}.response-nav{display:flex;gap:8px;overflow-x:auto;border-bottom:1px solid #ececf1}.response-nav button{padding:8px 10px;border:0;border-bottom:2px solid transparent;color:#777c89;background:transparent;cursor:pointer;white-space:nowrap}.response-nav button.active{color:#845ce9;border-bottom-color:#845ce9}.response-section pre{flex:1;max-height:250px;overflow:auto;margin:9px 0 0;padding:14px;border:1px solid #e8e9ef;border-radius:7px;color:#dce0f1;background:#202331;font-size:10px;white-space:pre-wrap;word-break:break-word}.response-empty{flex:1;display:flex;align-items:center;justify-content:center;flex-direction:column;color:#666b79}.response-empty span{width:60px;height:60px;display:grid;place-items:center;border-radius:17px;color:#b7bac4;background:#fafaff;font-size:28px}.response-empty p{font-size:10px}
.environment-manager{min-height:430px;display:grid;grid-template-columns:190px minmax(0,1fr);border:1px solid #e8e9ef;border-radius:8px;overflow:hidden}.environment-manager>aside{display:flex;flex-direction:column;padding:9px;background:#fafafd;border-right:1px solid #e8e9ef}.environment-manager>aside button{display:flex;flex-direction:column;gap:3px;padding:11px;border:0;border-radius:6px;color:#535865;background:transparent;text-align:left;cursor:pointer}.environment-manager>aside button.active{color:#7655df;background:#eee9ff}.environment-manager>aside small{color:#999da8;font-size:8px}.environment-manager>aside .new-environment{margin-top:7px;color:#825ce5;border:1px dashed #d8d3e8;text-align:center}.environment-manager>main{padding:18px}.environment-fields{display:grid;grid-template-columns:1fr 1fr;gap:12px}.environment-fields label{display:flex;flex-direction:column;gap:6px;color:#555b68;font-size:9px}.environment-fields .base-url{grid-column:1/-1}.environment-manager h4{margin:22px 0 8px}.environment-manager h4 small{margin-left:8px;color:#9296a2;font-weight:400}.variable-head,.variable-row{display:grid;grid-template-columns:minmax(130px,1fr) minmax(190px,1.5fr) 30px;align-items:center;gap:8px}.variable-head{height:32px;color:#888d99;font-size:8px}.variable-row{padding:4px 0}.dialog-spacer{display:inline-block;min-width:260px}.history-list{display:flex;flex-direction:column;gap:10px}.history-list article{padding:13px;border:1px solid #e8e9ef;border-radius:8px;background:#fff}.history-list article header{display:flex;justify-content:space-between}.history-list article header strong{color:#2c9b70}.history-list article p{margin:6px 0;color:#8b909c;font-size:9px}.history-list article pre{max-height:150px;overflow:auto;margin:0;padding:9px;border-radius:6px;color:#dfe3f2;background:#242735;font-size:8px;white-space:pre-wrap}
.editor-heading{display:flex;align-items:center;justify-content:space-between;margin-bottom:8px}.editor-heading h3{margin:0}.editor-heading>span,.body-tools,.row-actions{display:flex;align-items:center;gap:7px}.editor-heading button,.body-tools button,.row-actions button{padding:5px 9px;border:1px solid #e3e4ea;border-radius:5px;color:#666b79;background:#fff;font-size:8px;cursor:pointer}.editor-heading button:hover,.body-tools button:hover,.row-actions button:hover{color:#825be9;border-color:#baa6ed}.body-tools{margin:-4px 0 10px}.body-tools .el-select{width:210px}.row-actions .add-row{padding:9px 48px;border:0}.builtin-headers{margin-bottom:8px;padding:6px 10px;border:1px solid #ebe9f3;border-radius:7px;background:#faf9fd}.builtin-headers>div{display:grid;grid-template-columns:28px minmax(140px,1fr) minmax(160px,1.4fr) 100px;align-items:center;min-height:30px;border-bottom:1px solid #efedf4}.builtin-headers>div:last-child{border-bottom:0}.builtin-headers span{font-size:9px}.builtin-headers code{overflow:hidden;color:#747986;font-size:8px;text-overflow:ellipsis;white-space:nowrap}.builtin-headers small{color:#a0a4ae;font-size:8px}.contract-row{display:grid;grid-template-columns:minmax(150px,1fr) 140px 150px 150px minmax(180px,1.1fr);align-items:center;gap:10px;margin-bottom:10px;padding:10px 13px;border:1px solid #e7e3f4;border-radius:8px;background:#faf9ff;color:#454a57;font-size:9px}.dialog-tip{margin:-4px 0 12px;color:#777c89;font-size:9px}.cookie-manager{min-height:300px}.cookie-manager-head{display:flex;align-items:center;justify-content:space-between;margin-bottom:13px;padding:10px 12px;border-radius:7px;background:#f7f5ff}.history-filters{display:grid;grid-template-columns:minmax(0,1fr) 140px;gap:8px;margin-bottom:4px}.history-list article footer{display:flex;justify-content:flex-end;padding-top:5px}
.case-toolbar{display:flex;align-items:center;gap:12px;margin-bottom:14px}.case-toolbar span{color:#8b909c;font-size:9px}.case-list{display:flex;flex-direction:column;gap:8px}.case-list article{display:grid;grid-template-columns:minmax(0,1fr) 44px 44px;align-items:center;padding:6px 8px;border:1px solid #e8e9ef;border-radius:8px}.case-list article.active{border-color:#9b7bea;background:#f7f4ff}.case-main{display:flex;min-width:0;flex-direction:column;gap:5px;padding:8px;border:0;background:transparent;text-align:left;cursor:pointer}.case-main strong,.case-main small{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.case-main small{color:#989ca7;font-size:8px}
.protocol-tabs{display:grid;grid-template-columns:repeat(3,1fr);gap:4px;margin-bottom:10px;padding:3px;border-radius:8px;background:#f0f1f5}.protocol-tabs button{padding:7px 3px;border:0;border-radius:6px;color:#777c89;background:transparent;font-size:8px;cursor:pointer}.protocol-tabs button.active{color:#7757df;background:#fff;box-shadow:0 1px 5px rgba(50,50,70,.08)}.protocol-guide{padding:15px 9px;border:1px dashed #dedbe9;border-radius:8px;color:#626775;background:#fff}.protocol-guide strong{font-size:10px}.protocol-guide p{margin:6px 0 0;color:#999da8;font-size:8px;line-height:1.6}.protocol-studio{height:100%;display:flex;min-width:0;flex-direction:column;overflow:auto;background:#fff}.protocol-header{min-height:66px;display:flex;align-items:center;justify-content:space-between;padding:0 24px;border-bottom:1px solid #ececf1}.protocol-header>div{display:flex;flex-direction:column;gap:5px}.protocol-header strong{font-size:13px}.protocol-header small{color:#9095a2;font-size:8px}.connection-state{padding:5px 9px;border:1px solid #dcdee5;border-radius:14px;color:#777c89;background:#fafbfc;font:8px monospace}.connection-state.connected{color:#16855f;border-color:#bde7d6;background:#edf9f4}.connection-state.closed,.connection-state.disconnected{color:#9a6570}.protocol-connect-bar{display:grid;grid-template-columns:minmax(0,1fr) 90px;gap:10px;padding:14px 24px;border-bottom:1px solid #ececf1}.protocol-config{padding:12px 24px;border-bottom:1px solid #ececf1}.ws-workspace{min-height:420px;display:grid;grid-template-columns:minmax(0,1.35fr) minmax(280px,.65fr);flex:1}.ws-messages{min-width:0;display:flex;flex-direction:column;border-right:1px solid #ececf1}.ws-messages>header,.grpc-response>header{height:44px;display:flex;align-items:center;justify-content:space-between;padding:0 18px;border-bottom:1px solid #ececf1}.ws-messages>header button{border:0;color:#8a60e9;background:transparent;cursor:pointer}.ws-message-list{flex:1;overflow:auto;padding:13px}.ws-message-list article{margin:0 0 10px;padding:10px 12px;border:1px solid #e7e8ee;border-radius:8px;background:#fbfbfd}.ws-message-list article.out{margin-left:10%;border-color:#dcd2fa;background:#f8f5ff}.ws-message-list article.in{margin-right:10%;border-color:#cde9de;background:#f3fbf7}.ws-message-list article.system{border-style:dashed}.ws-message-list article span{color:#707582;font:8px monospace}.ws-message-list article time{float:right;color:#a0a4ae;font-size:7px}.ws-message-list article pre{overflow:auto;margin:7px 0 0;color:#3e4350;font:9px monospace;white-space:pre-wrap;word-break:break-word}.ws-compose{display:flex;flex-direction:column;gap:12px;padding:16px}.ws-compose>.el-button{align-self:flex-end}.grpc-connect-grid{display:grid;grid-template-columns:minmax(190px,1fr) minmax(240px,1.4fr) 150px 110px;align-items:end;gap:12px;padding:14px 24px;border-bottom:1px solid #ececf1}.grpc-connect-grid label{display:flex;flex-direction:column;gap:6px;color:#555b68;font-size:8px}.grpc-workspace{min-height:500px;display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);flex:1}.grpc-workspace>div{min-width:0;padding:18px 24px}.grpc-workspace>div:first-child{border-right:1px solid #ececf1}.grpc-workspace h3{margin:18px 0 8px;font-size:10px}.grpc-response{display:flex;flex-direction:column}.grpc-response>header{margin:-18px -24px 14px}.grpc-response pre{flex:1;overflow:auto;margin:0;padding:14px;border-radius:7px;color:#dce0f1;background:#202331;font-size:9px;white-space:pre-wrap;word-break:break-word}
@media(max-width:1100px){.studio-shell{grid-template-columns:220px minmax(0,1fr)}.request-nav{overflow-x:auto}.param-head,.param-row{grid-template-columns:30px 100px 120px 80px 75px 100px 25px}.environment-select{display:none}}
</style>
