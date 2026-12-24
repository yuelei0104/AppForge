<script setup lang="ts">
import BasicLayout from '@/layouts/BasicLayout.vue'
</script>

<template>
  <a-config-provider
    :theme="{
      token: {
        colorPrimary: '#1C1B19',
        colorInfo: '#2f3fa8',
        colorSuccess: '#16A34A',
        colorWarning: '#b7791f',
        colorError: '#DC2626',
        colorText: '#1C1B19',
        colorTextSecondary: '#52525B',
        colorBorder: '#E6E2D8',
        colorBgBase: '#FFFFFF',
        colorBgLayout: '#F7F5F0',
        borderRadius: 10,
        fontFamily:
          'Inter, -apple-system, BlinkMacSystemFont, Segoe UI, PingFang SC, Microsoft YaHei, Noto Sans SC, sans-serif',
      },
    }"
  >
    <BasicLayout />
  </a-config-provider>
</template>
