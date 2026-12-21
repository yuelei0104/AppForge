<script setup lang="ts">
import BasicLayout from '@/layouts/BasicLayout.vue'
</script>

<template>
  <a-config-provider
    :theme="{
      token: {
        colorPrimary: '#18181B',
        colorInfo: '#2f3fa8',
        colorSuccess: '#2f7d5a',
        colorWarning: '#b7791f',
        colorError: '#b23a2c',
        colorText: '#18181B',
        colorTextSecondary: '#52525B',
        colorBorder: '#E5E2DC',
        colorBgBase: '#FFFFFF',
        colorBgLayout: '#F3F1EC',
        borderRadius: 10,
        fontFamily:
          'Inter, -apple-system, BlinkMacSystemFont, Segoe UI, PingFang SC, Microsoft YaHei, Noto Sans SC, sans-serif',
      },
    }"
  >
    <BasicLayout />
  </a-config-provider>
</template>
