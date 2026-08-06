<template>
  <main class="login-page">
    <div class="top-brand">
      <div class="brand-emblem"><i></i><i></i><span></span></div>
      <div><strong>安擎</strong><small>AEGIS SECURITY PLATFORM</small></div>
      <em>ENTERPRISE</em>
    </div>

    <section class="vision">
      <div class="vision-copy">
        <p class="eyebrow"><span></span>UNIFIED SECURITY OPERATIONS</p>
        <h1>看清每一次威胁<br /><em>守住每一处边界</em></h1>
        <p class="intro">统一接入多厂商安全设备，让分散的告警汇成清晰、可信、可行动的安全脉络。</p>
      </div>

      <div class="security-visual">
        <div class="scan-line"></div>
        <div class="visual-ring ring-1"></div>
        <div class="visual-ring ring-2"></div>
        <div class="visual-ring ring-3"></div>
        <div class="shield">
          <span></span>
          <i></i>
          <b>A</b>
        </div>
        <div class="node node-1"><i></i><span>API GATEWAY</span></div>
        <div class="node node-2"><i></i><span>ALERT ENGINE</span></div>
        <div class="node node-3"><i></i><span>ZERO TRUST</span></div>
      </div>

      <div class="trust-strip">
        <div><span>01</span><strong>多源接入</strong><small>MULTI-VENDOR</small></div>
        <div><span>02</span><strong>实时采集</strong><small>REAL-TIME</small></div>
        <div><span>03</span><strong>统一分析</strong><small>NORMALIZATION</small></div>
        <div><span>04</span><strong>安全合规</strong><small>COMPLIANCE</small></div>
      </div>
    </section>

    <section class="access">
      <div class="access-panel">
        <div class="access-head">
          <span class="secure-chip"><i></i>SECURE ACCESS</span>
          <h2>欢迎回来</h2>
          <p>登录企业安全运营控制台</p>
        </div>
        <el-form ref="formRef" :model="form" :rules="rules" @keyup.enter="submit">
          <label class="field-label">账号 / USER ACCOUNT</label>
          <el-form-item prop="username">
            <el-input v-model="form.username" size="large" placeholder="请输入平台账号" autocomplete="username">
              <template #prefix><el-icon><User /></el-icon></template>
            </el-input>
          </el-form-item>
          <div class="field-row"><label class="field-label">密码 / PASSWORD</label><span>忘记密码？</span></div>
          <el-form-item prop="password">
            <el-input v-model="form.password" size="large" type="password" show-password
                      placeholder="请输入登录密码" autocomplete="current-password">
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>
          <div class="login-options"><el-checkbox v-model="remember">保持登录状态</el-checkbox><span><i></i>加密连接已建立</span></div>
          <el-button class="submit" type="primary" size="large" :loading="loading" @click="submit">
            <span>进入安全运营中心</span><el-icon><Right /></el-icon>
          </el-button>
        </el-form>
        <div class="access-footer">
          <span><el-icon><Lock /></el-icon>登录行为将被审计记录</span>
          <em>V1.0.0</em>
        </div>
      </div>
      <p class="copyright">© 2026 AEGIS SECURITY · 企业级统一安全运营平台</p>
    </section>
  </main>
</template>

<script setup>
import { Lock, Right, User } from '@element-plus/icons-vue'
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../store/auth'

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
  } finally { loading.value = false }
}
</script>

<style scoped lang="scss">
.login-page {
  min-height:100vh;position:relative;display:grid;grid-template-columns:minmax(620px,1.15fr) minmax(500px,.85fr);overflow:hidden;
  background:#fafafd;
  &::before { content:"";position:absolute;inset:0 42% 0 0;pointer-events:none;background:radial-gradient(circle at 50% 45%,rgba(91,85,231,.08),transparent 32%); }
}
.top-brand { height:76px;position:absolute;z-index:4;top:0;left:0;display:flex;align-items:center;padding:0 40px; }
.brand-emblem { position:relative;width:36px;height:36px;margin-right:11px;border-radius:10px;background:linear-gradient(145deg,#7872f2,#4d46d6);box-shadow:0 8px 20px rgba(91,85,231,.18);i{display:none}span{position:absolute;inset:0;display:grid;place-items:center;&::before{content:"A";color:#fff;font:800 italic 17px Inter}} }
.top-brand > div:nth-child(2) { display:flex;flex-direction:column;strong{color:#171923;font-size:18px;letter-spacing:.15em}small{margin-top:3px;color:#9699a4;font:7px Inter;letter-spacing:.16em} }
.top-brand em { margin-left:14px;padding:3px 6px;color:#5b55e7;border:1px solid #dedcfb;border-radius:4px;background:#f2f1ff;font:7px Inter;font-style:normal;letter-spacing:.08em; }
.vision { position:relative;display:flex;flex-direction:column;justify-content:center;padding:110px 7vw 75px;border-right:1px solid #ebecef; }
.vision-copy { position:relative;z-index:3;max-width:620px; }
.eyebrow { display:flex;align-items:center;gap:9px;margin:0;color:#5b55e7;font:700 9px Inter;letter-spacing:.2em;span{width:24px;height:1px;background:#5b55e7} }
h1 { margin:22px 0 21px;color:#12141d;font-size:clamp(48px,4vw,68px);font-weight:650;line-height:1.18;letter-spacing:-.05em;em{color:#5b55e7;font-style:normal} }
.intro { max-width:520px;margin:0;color:#747986;font-size:14px;line-height:1.9;letter-spacing:.01em; }
.security-visual { width:430px;height:430px;position:absolute;left:42%;top:50%;transform:translate(-3%,-50%);opacity:.48;pointer-events:none; }
.visual-ring { position:absolute;border:1px solid rgba(91,85,231,.15);border-radius:50%; }
.ring-1 { inset:68px;animation:rotate 25s linear infinite;&::before{content:"";position:absolute;width:7px;height:7px;left:18%;top:5%;border-radius:50%;background:#5b55e7} }
.ring-2 { inset:30px;border-style:dashed;opacity:.55;animation:rotate 40s linear reverse infinite; }
.ring-3 { inset:0;border-color:rgba(91,85,231,.06);box-shadow:0 0 0 38px rgba(91,85,231,.018),0 0 0 78px rgba(91,85,231,.01); }
@keyframes rotate{to{transform:rotate(360deg)}}
.scan-line { position:absolute;left:48px;right:48px;top:50%;height:1px;background:linear-gradient(90deg,transparent,rgba(91,85,231,.45),transparent);animation:scan 4s ease-in-out infinite; }
@keyframes scan{50%{transform:translateY(125px);opacity:.2}}
.shield { width:108px;height:126px;position:absolute;left:161px;top:149px;display:grid;place-items:center;clip-path:polygon(50% 0,92% 16%,87% 70%,50% 100%,13% 70%,8% 16%);background:#5b55e7;filter:drop-shadow(0 15px 25px rgba(91,85,231,.18));span{position:absolute;inset:4px;clip-path:inherit;background:#f8f8ff}i{position:absolute;inset:20px;clip-path:inherit;border:1px solid #817cf0}b{position:relative;color:#5b55e7;font:700 26px Inter} }
.node { position:absolute;display:flex;align-items:center;gap:8px;color:#78758f;font:7px Inter;letter-spacing:.12em;i{width:7px;height:7px;border:1px solid #5b55e7;border-radius:50%} }
.node-1{left:20px;top:130px}.node-2{right:0;top:210px}.node-3{left:50px;bottom:78px}
.trust-strip { position:relative;z-index:3;display:grid;grid-template-columns:repeat(4,1fr);max-width:660px;margin-top:74px;padding-top:22px;border-top:1px solid #e4e5eb; }
.trust-strip > div { display:grid;grid-template-columns:30px 1fr;grid-template-rows:1fr 1fr;span{grid-row:1/3;color:#5b55e7;font:10px monospace}strong{color:#666b78;font-size:9px;font-weight:550}small{color:#a0a3ad;font:6px Inter;letter-spacing:.1em} }
.access { position:relative;z-index:2;display:flex;flex-direction:column;align-items:center;justify-content:center;background:#fff; }
.access-panel { width:410px;padding:42px 44px 28px;border:1px solid #e7e8ed;border-radius:14px;background:#fff;box-shadow:0 24px 65px rgba(30,31,45,.07); }
.secure-chip { display:inline-flex;align-items:center;gap:7px;padding:4px 7px;border:1px solid #dddcfa;border-radius:4px;color:#5b55e7;background:#f4f3ff;font:7px Inter;letter-spacing:.14em;i{width:5px;height:5px;border-radius:50%;background:#32ad7c} }
.access-head h2 { margin:20px 0 7px;color:#171923;font-size:27px;font-weight:650;letter-spacing:-.02em; }
.access-head p { margin:0 0 31px;color:#8d919c;font-size:11px; }
.field-label { display:block;margin:0 0 7px;color:#777b87;font:7px Inter;letter-spacing:.12em; }
.field-row { display:flex;justify-content:space-between;align-items:center;margin-top:2px;span{color:#5b55e7;font-size:8px;cursor:pointer} }
.access :deep(.el-input__wrapper) { min-height:46px;padding:0 13px;background:#fff; }
.access :deep(.el-form-item) { margin-bottom:20px; }
.access :deep(.el-input__prefix) { color:#858995; }
.login-options { display:flex;align-items:center;justify-content:space-between;margin:-2px 0 23px;color:#7c808b;font-size:9px;>span{display:flex;align-items:center;gap:6px}i{width:5px;height:5px;border-radius:50%;background:#31ad7b} }
.access :deep(.el-checkbox__label) { color:#737783;font-size:9px; }
.submit { width:100%;height:46px;border:0;border-radius:8px;background:#5b55e7;box-shadow:0 10px 25px rgba(91,85,231,.18);font-size:11px;letter-spacing:.08em;span{display:flex;align-items:center;justify-content:center;gap:12px}.el-icon{transition:transform .2s}.el-button:hover .el-icon{transform:translateX(3px)} }
.access-footer { display:flex;align-items:center;justify-content:space-between;margin-top:28px;padding-top:18px;border-top:1px solid #ebecef;color:#999ca6;font-size:8px;span{display:flex;align-items:center;gap:6px}em{font:7px Inter;font-style:normal;letter-spacing:.1em} }
.copyright { position:absolute;bottom:28px;margin:0;color:#a1a4ad;font:7px Inter;letter-spacing:.08em; }
</style>
