<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authState, buildMenu, signOut } from '@/auth/session'
import { createApi } from '@/api/client'

const router = useRouter()
const api = createApi()
const session = computed(() => authState.session)
const menus = computed(() => (session.value ? buildMenu(session.value.menus, session.value.permissions) : []))

const classLabel = computed(() => {
  const level = session.value?.user.max_classification ?? 0
  return ['', '公开', '内部', '敏感', '核心'][level] ?? '未定'
})

async function logout() {
  try {
    await api.logout()
  } catch {
    /* 凭据可能已过期，登出仍要清空本地会话 */
  }
  signOut()
  ElMessage.success('已退出登录')
  router.push('/login')
}
</script>

<template>
  <el-container class="layout">
    <el-aside width="228px" class="layout__aside">
      <div class="brand">
        <div class="brand__mark">SZ</div>
        <div>
          <div class="brand__name">政务数据治理</div>
          <div class="brand__sub">出口套退税识别</div>
        </div>
      </div>
      <el-menu :default-active="$route.path" router class="layout__menu" background-color="transparent">
        <template v-for="menu in menus" :key="menu.key">
          <el-sub-menu v-if="menu.children && menu.children.length" :index="menu.path">
            <template #title>{{ menu.label }}</template>
            <el-menu-item v-for="child in menu.children" :key="child.key" :index="child.path">
              {{ child.label }}
            </el-menu-item>
          </el-sub-menu>
          <el-menu-item v-else :index="menu.path">{{ menu.label }}</el-menu-item>
        </template>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="layout__header">
        <div class="identity">
          <el-tag effect="plain" type="info">{{ session?.user.role_label }}</el-tag>
          <span class="identity__item">部门 {{ session?.user.department }}</span>
          <span class="identity__item">辖区 {{ session?.user.jurisdiction }}</span>
          <el-tooltip content="当前数据分级上限，高于上限的敏感字段将被脱敏" placement="bottom">
            <el-tag :type="(session?.user.max_classification ?? 0) >= 3 ? 'warning' : 'success'" effect="light">
              分级上限 {{ classLabel }}
            </el-tag>
          </el-tooltip>
          <span class="identity__item">时间窗 {{ session?.user.time_window_days }} 天</span>
        </div>
        <el-dropdown @command="(command: string) => command === 'logout' && logout()">
          <span class="user">
            {{ session?.user.display_name }}（{{ session?.user.username }}）
            <el-icon><arrow-down /></el-icon>
          </span>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item disabled>角色：{{ session?.user.role_label }}</el-dropdown-item>
              <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </el-header>
      <el-main class="layout__main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.layout {
  min-height: 100vh;
}
.layout__aside {
  background: linear-gradient(180deg, #10243f 0%, #16324f 100%);
  color: #dce6f2;
  padding: 14px 8px;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 12px 18px;
}
.brand__mark {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: #1f6feb;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  letter-spacing: 1px;
}
.brand__name {
  font-weight: 600;
  font-size: 15px;
  color: #fff;
}
.brand__sub {
  font-size: 11px;
  color: #8fa6c0;
}
.layout__menu {
  border-right: none;
}
.layout__menu :deep(.el-menu-item),
.layout__menu :deep(.el-sub-menu__title) {
  color: #c4d3e4;
  border-radius: 8px;
  margin: 2px 6px;
}
.layout__menu :deep(.el-menu-item.is-active) {
  background: rgba(31, 111, 235, 0.28);
  color: #fff;
}
.layout__menu :deep(.el-menu-item:hover),
.layout__menu :deep(.el-sub-menu__title:hover) {
  background: rgba(255, 255, 255, 0.06);
}
.layout__header {
  background: #fff;
  border-bottom: 1px solid #e8ecf1;
  height: 58px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.identity {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.identity__item {
  color: #7a8899;
  font-size: 12px;
}
.user {
  display: flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;
  color: #1f2d3d;
}
.layout__main {
  padding: 0;
  background: var(--sjzl-bg);
}
</style>