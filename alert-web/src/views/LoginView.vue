<template>
  <main class="login-page">
    <section class="product-panel">
      <div class="brand">
        <strong class="brand-name">AiForge</strong>
        <span class="brand-divider" aria-hidden="true"></span>
        <small class="brand-title">安擎能力锻造平台</small>
      </div>

      <div class="product-copy">
        <p class="eyebrow">API INTEGRATION WORKSPACE</p>
        <h1>让每一个产品接口，<em>都能快速接入与复用</em></h1>
        <p>从接口文档到可执行能力，统一完成接入、调试、验证与沉淀。</p>
      </div>

      <div class="capability-flow" aria-label="平台能力链">
        <template v-for="(capability, index) in capabilities" :key="capability">
          <span class="capability-item">{{ capability }}</span>
          <i v-if="index < capabilities.length - 1" aria-hidden="true"></i>
        </template>
      </div>
    </section>

    <section class="access-panel">
      <div class="access-content">
        <div class="access-head">
          <p>PLATFORM ACCESS</p>
          <h2>登录平台</h2>
          <span>使用您的平台账号继续</span>
        </div>

        <el-form ref="formRef" :model="form" :rules="rules" @keyup.enter="submit">
          <label class="field-label">账号</label>
          <el-form-item prop="username">
            <el-input v-model="form.username" size="large" placeholder="请输入平台账号" autocomplete="username">
              <template #prefix><el-icon><User /></el-icon></template>
            </el-input>
          </el-form-item>

          <label class="field-label">密码</label>
          <el-form-item prop="password">
            <el-input
              v-model="form.password"
              size="large"
              type="password"
              show-password
              placeholder="请输入登录密码"
              autocomplete="current-password"
            >
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>

          <div class="login-options">
            <el-checkbox v-model="remember">保持登录状态</el-checkbox>
          </div>

          <el-button class="submit" type="primary" size="large" :loading="loading" @click="submit">
            <span>进入平台</span><el-icon><Right /></el-icon>
          </el-button>
        </el-form>
      </div>
    </section>
  </main>
</template>

<script setup>
import { Lock, Right, User } from '@element-plus/icons-vue'
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../store/auth'

const capabilities = ['文档解析', 'API 管理', '接口调试', '自动化测试', 'Skill 生成']
const formRef = ref()
const loading = ref(false)
const remember = ref(true)
const form = reactive({ username: 'admin', password: '' })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}
const router = useRouter()
const auth = useAuthStore()

const submit = async () => {
  if (!await formRef.value.validate().catch(() => false)) return
  loading.value = true
  try {
    await auth.login(form)
    await router.replace('/dashboard')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped lang="scss">
:global(html), :global(body), :global(#app) { min-width: 0; min-height: 100%; }

.login-page {
  min-height: 100dvh;
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(420px, .8fr);
  overflow: hidden;
  color: #1b1d27;
  background: #f8f8ff;
}

.product-panel {
  min-width: 0;
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: clamp(42px, 7vw, 104px);
  overflow: hidden;
  border-right: 1px solid #e7e8ee;
  background:
    linear-gradient(135deg, rgba(91, 85, 231, .08), transparent 48%),
    #fafaff;

  &::before,
  &::after {
    content: '';
    position: absolute;
    border: 1px solid rgba(91, 85, 231, .12);
    border-radius: 50%;
    pointer-events: none;
  }

  &::before { width: 460px; height: 460px; right: -190px; bottom: -240px; }
  &::after { width: 280px; height: 280px; right: -70px; bottom: -150px; }
}

.brand {
  position: absolute;
  top: clamp(28px, 4vw, 48px);
  left: clamp(32px, 5vw, 76px);
  display: flex;
  align-items: center;
  gap: 12px;
  white-space: nowrap;

  .brand-name {
    color: #1b1d27;
    font-size: 22px;
    font-weight: 700;
    line-height: 1;
    letter-spacing: .04em;
  }

  .brand-divider {
    width: 1px;
    height: 16px;
    flex: 0 0 1px;
    background: #d8d9e2;
  }

  .brand-title {
    color: #9296a3;
    font-size: 11px;
    font-weight: 500;
    line-height: 1;
    letter-spacing: .08em;
  }
}

.product-copy {
  position: relative;
  z-index: 1;
  max-width: 660px;

  .eyebrow {
    margin: 0 0 18px;
    color: #5b55e7;
    font-size: 10px;
    font-weight: 700;
    letter-spacing: .16em;
  }

  h1 {
    max-width: 620px;
    margin: 0;
    color: #171923;
    font-size: clamp(42px, 4.4vw, 70px);
    font-weight: 650;
    line-height: 1.16;
    letter-spacing: -.06em;

    em { display: block; color: #5b55e7; font-style: normal; }
  }

  > p:last-child {
    max-width: 500px;
    margin: 24px 0 0;
    color: #747986;
    font-size: 14px;
    line-height: 1.9;
  }
}

.capability-flow {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  max-width: 700px;
  margin-top: 58px;
  color: #656978;

  .capability-item {
    padding: 8px 11px;
    border: 1px solid #e0e0f4;
    border-radius: 6px;
    background: rgba(255, 255, 255, .74);
    font-size: 11px;
    line-height: 1;
    white-space: nowrap;
  }

  i {
    width: 18px;
    height: 1px;
    position: relative;
    flex: 0 0 18px;
    background: #b6b3ef;

    &::after {
      content: '';
      width: 4px;
      height: 4px;
      position: absolute;
      top: -1.5px;
      right: 0;
      border-top: 1px solid #7a75e7;
      border-right: 1px solid #7a75e7;
      transform: rotate(45deg);
    }
  }
}

.access-panel {
  display: grid;
  place-items: center;
  padding: 36px;
  background: #fff;
}

.access-content { width: min(100%, 380px); }

.access-head {
  margin-bottom: 34px;

  p {
    margin: 0 0 17px;
    color: #5b55e7;
    font-size: 9px;
    font-weight: 700;
    letter-spacing: .16em;
  }

  h2 { margin: 0 0 8px; color: #1b1d27; font-size: 30px; font-weight: 650; letter-spacing: -.035em; }
  span { color: #9296a3; font-size: 12px; }
}

.field-label { display: block; margin-bottom: 8px; color: #666b78; font-size: 11px; font-weight: 600; }
.access-panel :deep(.el-form-item) { margin-bottom: 20px; }
.access-panel :deep(.el-input__wrapper) { min-height: 48px; padding: 0 13px; }
.access-panel :deep(.el-input__prefix) { color: #858995; }
.access-panel :deep(.el-checkbox__label) { color: #737783; font-size: 11px; }

.login-options { margin: -2px 0 24px; }

.submit {
  width: 100%;
  height: 48px;
  border: 0;
  border-radius: 8px;
  background: #5b55e7;
  box-shadow: 0 10px 22px rgba(91, 85, 231, .16);
  font-size: 13px;
  letter-spacing: .04em;

  span { display: inline-flex; align-items: center; gap: 10px; }
  &:hover { background: #4c46d8; }
  &:focus-visible { outline: 3px solid rgba(91, 85, 231, .28); outline-offset: 3px; }
}

.access-panel :deep(.el-input__wrapper:focus-within) { outline: 3px solid rgba(91, 85, 231, .12); outline-offset: 2px; }

@media (prefers-reduced-motion: no-preference) {
  .capability-flow i::after { animation: capability-flow 2.2s ease-in-out infinite; }
}

@keyframes capability-flow {
  50% { transform: translateX(2px) rotate(45deg); }
}

@media (max-width: 900px) {
  .login-page { grid-template-columns: 1fr; overflow: visible; }
  .product-panel { min-height: 430px; padding: 132px clamp(32px, 7vw, 72px) 58px; border-right: 0; border-bottom: 1px solid #e7e8ee; }
  .access-panel { min-height: 520px; }
}

@media (max-width: 600px) {
  .product-panel { min-height: auto; padding: 116px 24px 38px; }
  .brand { top: 27px; left: 24px; gap: 9px; }
  .brand .brand-name { font-size: 19px; }
  .brand .brand-title { font-size: 10px; }
  .product-copy h1 { font-size: clamp(34px, 10vw, 45px); }
  .product-copy > p:last-child { margin-top: 18px; font-size: 13px; }
  .capability-flow { gap: 7px; margin-top: 34px; }
  .capability-flow .capability-item { padding: 7px 9px; font-size: 10px; }
  .capability-flow i { display: none; }
  .access-panel { min-height: auto; padding: 56px 24px; }
}
</style>
