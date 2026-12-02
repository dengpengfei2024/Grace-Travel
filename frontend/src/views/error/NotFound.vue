<template>
  <div class="tea-page notfound-page">
    <a-result status="404" title="页面不存在" subtitle="你访问的页面可能已被移除、重命名，或链接地址有误。">
      <template #extra>
        <a-button type="primary" @click="goWorkbench">返回工作台</a-button>
        <a-button @click="goBack">返回上一页</a-button>
      </template>
    </a-result>
  </div>
</template>

<script setup>
import { useRouter } from 'vue-router'

/** 404 页：保持简洁专业，不加入场动画 */
const router = useRouter()

function goWorkbench() {
  router.push('/workbench')
}

/** 返回上一页；直接打开链接没有历史记录时兜底回工作台 */
function goBack() {
  if (window.history.length > 1) {
    router.back()
  } else {
    router.push('/workbench')
  }
}
</script>

<style scoped lang="less">
.notfound-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
}
</style>