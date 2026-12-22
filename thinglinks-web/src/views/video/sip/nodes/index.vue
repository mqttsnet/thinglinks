<template>
  <PageWrapper dense contentFullHeight>
    <div class="sip-nodes-page">
      <!-- 服务信息概览 -->
      <a-row :gutter="16" class="info-cards">
        <a-col :span="8">
          <a-card hoverable>
            <a-statistic :title="t('video.sip.nodes.listenPort')" :value="serverInfo.port || '-'" :value-style="{ color: '#1890ff' }">
              <template #prefix>
                <ApiOutlined />
              </template>
            </a-statistic>
          </a-card>
        </a-col>
        <a-col :span="8">
          <a-card hoverable>
            <a-statistic :title="t('video.sip.nodes.commandTimeout')" :value-style="{ color: '#52c41a' }">
              <template #prefix>
                <ClockCircleOutlined />
              </template>
              <template #formatter>
                {{ serverInfo.timeout ? serverInfo.timeout + ' ms' : '-' }}
              </template>
            </a-statistic>
          </a-card>
        </a-col>
        <a-col :span="8">
          <a-card hoverable>
            <a-statistic :title="t('video.sip.nodes.nodeCount')" :value="serverInfo.nodeCount ?? serverInfo.nodes?.length ?? 0" :value-style="{ color: '#722ed1' }">
              <template #prefix>
                <ClusterOutlined />
              </template>
            </a-statistic>
          </a-card>
        </a-col>
      </a-row>

      <!-- 集群节点列表 -->
      <a-card :title="t('video.sip.nodes.clusterNodes')" class="nic-card" :loading="loading">
        <template #extra>
          <a-button size="small" preIcon="ant-design:reload-outlined" @click="loadData">
            {{ t('common.refresh') }}
          </a-button>
        </template>

        <a-alert
          type="info"
          show-icon
          :message="t('video.sip.nodes.readonlyHint')"
          class="node-hint"
        />

        <a-row :gutter="[16, 16]">
          <a-col :xs="24" :sm="24" :md="12" :lg="8" v-for="node in serverInfo.nodes" :key="node.instanceId">
            <a-card size="small" hoverable class="nic-item">
              <div class="node-head">
                <ClusterOutlined :style="{ fontSize: '20px', color: node.onlineStatus ? '#1890ff' : '#bfbfbf' }" />
                <span class="node-id" :title="node.instanceId">{{ node.instanceId }}</span>
                <a-badge
                  :status="node.onlineStatus ? 'success' : 'error'"
                  :text="node.onlineStatus ? t('video.sip.nodes.online') : t('video.sip.nodes.offline')"
                />
              </div>

              <!-- 接入地址：摄像头「SIP 服务器地址 / 端口」要填的值，由运维在部署编排里按实例注入 -->
              <div class="node-row">
                <span class="node-label">
                  {{ t('video.sip.nodes.accessAddress') }}
                  <a-tooltip :title="t('video.sip.nodes.accessAddressHelp')">
                    <QuestionCircleOutlined class="node-help" />
                  </a-tooltip>
                </span>
                <span class="node-value">
                  <a-typography-text
                    v-if="node.publicHost"
                    strong
                    copyable
                  >{{ node.publicHost }}:{{ node.publicPort || serverInfo.port }}</a-typography-text>
                  <a-tooltip v-else :title="t('video.sip.nodes.accessAddressMissing')">
                    <a-tag color="warning">{{ t('video.sip.nodes.notConfigured') }}</a-tag>
                  </a-tooltip>
                </span>
              </div>

              <!-- 监听网卡：进程实际绑定的网卡，纯诊断，不是摄像头该连的地址 -->
              <div class="node-row node-row--top">
                <span class="node-label">
                  {{ t('video.sip.nodes.monitorNic') }}
                  <a-tooltip :title="t('video.sip.nodes.monitorNicHelp')">
                    <QuestionCircleOutlined class="node-help" />
                  </a-tooltip>
                </span>
                <span class="node-value">
                  <a-tag v-for="ip in node.monitorIps" :key="ip" class="node-nic-tag">{{ ip }}</a-tag>
                  <span v-if="!node.monitorIps?.length">-</span>
                </span>
              </div>

              <div class="node-row">
                <span class="node-label">{{ t('video.sip.nodes.lastHeartbeat') }}</span>
                <span class="node-value">{{ node.registerTime || '-' }}</span>
              </div>
            </a-card>
          </a-col>

          <a-col :span="24" v-if="!loading && !serverInfo.nodes?.length">
            <a-empty :description="t('video.sip.nodes.noNode')" />
          </a-col>
        </a-row>
      </a-card>

    </div>
  </PageWrapper>
</template>

<script lang="ts" setup>
  import { reactive, ref, onMounted } from 'vue';
  import { PageWrapper } from '/@/components/Page';
  import { ApiOutlined, ClockCircleOutlined, ClusterOutlined, QuestionCircleOutlined } from '@ant-design/icons-vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { getServerInfo } from '/@/api/video/sip/sipConfig';
  import type { SipServerInfo } from '/@/api/video/sip/model/sipConfigModel';

  const { t } = useI18n();

  const serverInfo = reactive<SipServerInfo>({});
  const loading = ref(false);

  onMounted(loadData);

  async function loadData() {
    loading.value = true;
    try {
      const data = await getServerInfo();
      Object.assign(serverInfo, data);
    } catch (_) {
      // ignore
    } finally {
      loading.value = false;
    }
  }
</script>

<style lang="less" scoped>
  .sip-nodes-page {
    display: flex;
    flex-direction: column;
    gap: 16px;
  }

  .node-hint {
    margin-bottom: 16px;
  }

  .node-head {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 12px;

    .node-id {
      flex: 1;
      overflow: hidden;
      font-weight: 500;
      white-space: nowrap;
      text-overflow: ellipsis;
    }
  }

  .node-row {
    display: flex;
    align-items: center;
    margin-top: 6px;
    font-size: 13px;

    &--top {
      align-items: flex-start;
    }

    .node-label {
      flex: 0 0 96px;
      color: rgb(0 0 0 / 45%);
    }

    .node-value {
      flex: 1;
      word-break: break-word;

      &--strong {
        font-weight: 500;
      }
    }

    .node-help {
      margin-left: 4px;
      color: rgb(0 0 0 / 25%);
    }

    .node-nic-tag {
      margin-bottom: 4px;
    }
  }

  .info-cards {
    .ant-card {
      border-radius: 8px;
    }
  }

  .nic-card {
    border-radius: 8px;
  }

  .nic-item {
    border-radius: 8px;

    .nic-content {
      display: flex;
      align-items: center;
      gap: 12px;
    }

    .nic-icon {
      flex-shrink: 0;
    }

    .nic-info {
      flex: 1;
      min-width: 0;

      .nic-ip {
        font-size: 15px;
        font-weight: 500;
        color: rgba(0, 0, 0, 0.85);
        word-break: break-word;
      }

      .nic-label {
        font-size: 12px;
        color: rgba(0, 0, 0, 0.45);
        margin-top: 2px;
      }
    }

    .nic-status {
      flex-shrink: 0;
    }
  }
</style>
