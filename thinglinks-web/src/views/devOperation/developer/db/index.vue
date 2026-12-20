<template>
  <div style="padding: 30px">
    <p style="margin-bottom: 20px">
      监控页默认停用。给后端服务设置环境变量 DRUID_LOGIN_USERNAME 和
      DRUID_LOGIN_PASSWORD 并重启后，用这个账号登录查看。
    </p>
    <div v-for="(path, name) in services" :key="name" style="margin-bottom: 10px">
      {{ name }}:
      <a :href="buildUrl(path)" target="_blank"> 点击访问druid </a>
    </div>
  </div>
</template>

<script>
  import { buildDruidUrl } from './url.mjs';

  export default {
    data() {
      return {
        services: {
          'thinglinks-oauth-server': 'oauth',
          'thinglinks-generator-server': 'generator',
          'thinglinks-view-server': 'view',
          'thinglinks-system-server': 'system',
          'thinglinks-base-executor': 'base-executor',
          'thinglinks-mqs-server': 'mqs',
          'thinglinks-broker-server': 'broker',
          'thinglinks-iot-executor': 'iot-executor',
          'thinglinks-link-server': 'link',
          'thinglinks-tds-server': 'tds',
          'thinglinks-monitor-server': 'monitor',
          'thinglinks-rule-server': 'rule',
          'thinglinks-base-server': 'base',
          // ... 其他服务
        },
      };
    },
    methods: {
      buildUrl(path) {
        return buildDruidUrl(path, import.meta.env.VITE_PROXY, window.location.origin);
      },
    },
  };
</script>
