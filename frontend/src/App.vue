<template>
  <!-- 应用根组件：只负责渲染路由出口，鉴权与布局由 router / BasicLayout 承担 -->
  <router-view />
</template>

<script setup>
// 无额外逻辑：所有页面级布局在 layouts/BasicLayout.vue 中实现
</script>