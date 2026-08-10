# 接口调用全流程生成 Skill 设计

## 目标

在接口调试和自动化测试完成后，将一次 REST 接口调用或一条自动化接口链路生成可执行的标准 Skill。Skill 在平台内保存、预览并可下载为 ZIP；鉴权、令牌、Cookie、密钥和其他敏感参数仅以环境变量占位符输出。

## 范围

- 支持接口调试中的 REST 调用。
- 支持自动化测试已结束的运行记录，包括成功、断言失败和链路中断。
- 首版不生成 WebSocket、gRPC Skill。
- 生成包包含 `SKILL.md`、`agents/openai.yaml`、`scripts/invoke.py`、`references/api-flow.md` 和 `.env.example`。
- 支持 Skill 管理：列表、搜索、来源筛选、详情预览、下载和删除。
- 不包含 Skill 发布、安装到外部平台、市场分发和版本市场。

## 用户流程

### 接口调试

1. 用户执行 REST 调试。
2. 平台为本次执行创建稳定的 `executionId`，记录脱敏后的请求、响应、耗时、变量、前后置操作和断言结果。
3. 调试结果区显示“生成 Skill”。
4. 用户确认 Skill 名称和描述后提交生成。
5. 平台保存生成内容，用户可预览或下载 ZIP。

HTTP 错误、超时和连接失败也形成可追踪的失败快照；尚未开始执行的请求不能生成 Skill。

### 自动化测试

1. 用户运行自动化场景。
2. 运行结束后，在运行报告中显示“生成 Skill”。
3. 平台按 `runId` 读取步骤、变量传递、断言和每步结果生成 Skill。
4. 运行中的记录不能生成。

同一来源重复生成时提示用户更新现有 Skill 或取消，不静默创建重复记录。

## 生成包

```text
<skill-name>/
├── SKILL.md
├── agents/openai.yaml
├── scripts/invoke.py
├── references/api-flow.md
└── .env.example
```

`SKILL.md` 描述触发条件、执行顺序、环境变量和验证方式；`invoke.py` 使用 Python 标准库执行 REST 请求及自动化步骤；`api-flow.md` 记录脱敏后的请求、响应样例、变量提取、前后置操作和断言；`.env.example` 只列变量名、用途和空值。

## 脱敏规则

- `Authorization`、Cookie、Token、API Key、Secret、Password 等字段值替换为 `${ENV_NAME}`。
- URL、查询参数和请求体中命中敏感字段名的值同样替换。
- 响应中的令牌、会话 ID 等敏感字段替换；普通业务响应可保留为样例。
- 详情页、数据库生成内容和下载 ZIP 均只允许出现脱敏值。
- 下载前再次执行脱敏校验。

## 后端设计

新增统一 `SkillGenerationService`，接收两类来源：`MANUAL_DEBUG` 和 `AUTOMATION_RUN`。

接口：

- `POST /api/v1/apimgr/skills/from-debug/{executionId}`
- `POST /api/v1/apimgr/skills/from-automation/{runId}`
- `GET /api/v1/apimgr/skills`
- `GET /api/v1/apimgr/skills/{id}`
- `GET /api/v1/apimgr/skills/{id}/download`
- `DELETE /api/v1/apimgr/skills/{id}`

生成和删除仅允许管理员；普通登录用户可以列表、预览和下载。

接口调用日志扩展稳定的执行快照标识及脱敏快照内容，使调试结果和异常结果都能被生成器读取。自动化测试直接读取已有运行报告。

新增 `sec_generated_skill` 表，保存名称、描述、来源类型、来源 ID、协议、规范化文件内容 JSON、环境变量清单 JSON、创建人和时间。ZIP 不作为二进制长期存储，下载时由规范化文件内容实时生成。

## 前端设计

- 侧边栏新增“Skill 管理”入口。
- 列表展示名称、来源类型、来源名称、协议、创建人和生成时间。
- 详情抽屉展示 `SKILL.md`、流程说明、环境变量和包内文件。
- 接口调试结果区、自动化运行报告底部增加生成按钮。
- 生成弹窗只要求名称和描述，默认值由接口或场景名称填充。
- WebSocket、gRPC 不显示生成按钮。

## 错误处理

- 来源不存在、运行未结束、协议不支持、重复来源和权限不足返回明确业务错误。
- Skill 生成失败不影响原始调用记录或自动化报告。
- 删除只删除生成物，不删除原调试记录或自动化运行记录。

## 验收与测试

- REST 成功、HTTP 失败、超时三类执行均可生成。
- 自动化成功、断言失败、链路中断均可生成。
- 运行中的自动化记录不可生成。
- 详情、数据库内容和 ZIP 中不出现真实敏感值。
- `.env.example` 变量完整且值为空。
- ZIP 通过标准 Skill 结构校验。
- 配置环境变量后 `invoke.py` 可重放单接口和自动化步骤。
- 覆盖重复生成、权限、来源不存在、删除后下载等边界。
- 既有接口调试和自动化测试用例继续通过。
