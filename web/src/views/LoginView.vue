<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError, createApi } from '@/api/client'
import { signIn } from '@/auth/session'

const api = createApi()
const router = useRouter()
const route = useRoute()

const form = reactive({ username: 'customs01', password: 'Demo@123' })
const loading = ref(false)
const error = ref('')

const demoAccounts = [
  { username: 'customs01', label: '海关/税务业务人员', desc: '辖区宁波 · 分级 3 · 可核查嫌疑' },
  { username: 'analyst01', label: '数据分析师', desc: '全辖区 · 分级 3 · PPRL/ER 参数' },
  { username: 'algo01', label: '算法工程师', desc: '辖区深圳 · 分级 2 · 算法参数' },
  { username: 'dataadmin01', label: '数据管理员', desc: '全辖区 · 分级 4 · 接入与分级' },
  { username: 'security01', label: '安全合规官', desc: '全辖区 · 分级 4 · 审计与发布审批' },
  { username: 'sysadmin01', label: '系统管理员', desc: '全辖区 · 分级 2 · 只读全部模块' }
]

const redirect = computed(() => (typeof route.query.redirect === 'string' ? route.query.redirect : '/'))

function fill(username: string) {
  form.username = username
  form.password = 'Demo@123'
}

async function submit() {
  loading.value = true
  error.value = ''
  try {
    const response = await api.login(form.username, form.password)
    signIn(response)
    ElMessage.success(`欢迎，${response.user.display_name}`)
    router.push(redirect.value)
  } catch (exception) {
    error.value = exception instanceof ApiError ? exception.message : '登录失败，请检查平台层服务'
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  // 演示环境无自动填充；保留 onMounted 便于后续读取场景参数
})
</script>

<template>
  <div class="login">
    <section class="login__brand">
      <div class="login__mark">SZ</div>
      <h1>政务数据治理与出口套退税识别</h1>
      <p>保密对齐（PPRL）→ 实体融合（ER / GNN）→ 闭环反骗税。RBAC / ABAC / 资源级 / 数据级四层混合权限演示。</p>
      <ul class="login__points">
        <li>6 类角色菜单与字段差异由「角色 + 数据分级」共同决定</li>
        <li>行级辖区 / 分级上限 / 时间窗过滤，列级敏感字段自动脱敏</li>
        <li>登录 → 接入脱敏 → 检测 → 嫌疑清单 → 核查反馈 → 画像审计</li>
      </ul>
    </section>

    <section class="login__card">
      <h2>登录工作台</h2>
      <el-form :model="form" label-position="top" @submit.prevent="submit">
        <el-form-item label="账号">
          <el-input v-model="form.username" data-test="username" placeholder="演示账号" />
        </el-form-item>
        <el-form-item label="口令">
          <el-input v-model="form.password" data-test="password" type="password" show-password
            placeholder="演示口令 Demo@123" @keyup.enter="submit" />
        </el-form-item>
      </el-form>
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="login__error" />
      <el-button type="primary" :loading="loading" class="login__submit" data-test="login-submit" @click="submit">
        登录
      </el-button>

      <el-divider>演示账号（口令均为 Demo@123）</el-divider>
      <div class="login__accounts">
        <button v-for="account in demoAccounts" :key="account.username" type="button" class="login__account"
          :class="{ 'login__account--active': form.username === account.username }" @click="fill(account.username)">
          <span class="login__account-name">{{ account.label }}</span>
          <span class="login__account-desc">{{ account.username }} · {{ account.desc }}</span>
        </button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.login {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 1.1fr 0.9fr;
  background: radial-gradient(circle at 20% 20%, #1d3a5f 0%, #0e1c2e 55%, #0a1422 100%);
}
.login__brand {
  color: #e6eefb;
  padding: 96px 64px;
  display: flex;
  flex-direction: column;
  justify-content: center;
}
.login__mark {
  width: 52px;
  height: 52px;
  border-radius: 14px;
  background: #1f6feb;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 20px;
  letter-spacing: 1px;
  margin-bottom: 24px;
}
.login__brand h1 {
  font-size: 30px;
  margin: 0 0 12px;
  line-height: 1.35;
}
.login__brand p {
  color: #9fb4cc;
  line-height: 1.8;
  max-width: 520px;
}
.login__points {
  margin-top: 18px;
  padding-left: 18px;
  color: #9fb4cc;
  line-height: 2;
  font-size: 13px;
}
.login__card {
  background: #fff;
  border-radius: 20px 0 0 20px;
  padding: 56px 48px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  box-shadow: -20px 0 60px rgba(6, 16, 30, 0.35);
}
.login__card h2 {
  margin: 0 0 20px;
  font-size: 22px;
}
.login__error {
  margin-bottom: 12px;
}
.login__submit {
  width: 100%;
}
.login__accounts {
  display: grid;
  gap: 8px;
}
.login__account {
  text-align: left;
  background: #f6f8fb;
  border: 1px solid #e6ebf2;
  border-radius: 10px;
  padding: 10px 12px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 2px;
  transition: all 0.15s ease;
}
.login__account:hover {
  border-color: #8fb4f7;
  background: #f0f5ff;
}
.login__account--active {
  border-color: #1f6feb;
  background: #eaf1ff;
}
.login__account-name {
  font-weight: 600;
  color: #1f2d3d;
  font-size: 13px;
}
.login__account-desc {
  color: #7a8899;
  font-size: 12px;
}
@media (max-width: 960px) {
  .login {
    grid-template-columns: 1fr;
  }
  .login__brand {
    padding: 40px 28px 0;
  }
  .login__card {
    border-radius: 20px 20px 0 0;
    padding: 32px 24px;
  }
}
</style>