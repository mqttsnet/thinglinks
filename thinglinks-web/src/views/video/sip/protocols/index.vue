<template>
  <div class="protocol-access">
    <a-alert type="info" show-icon class="protocol-access__hint">
      <template #message>{{ t('video.sip.protocols.hint') }}</template>
    </a-alert>

    <a-spin :spinning="loading">
      <a-row :gutter="[16, 16]">
        <a-col v-for="item in protocols" :key="item.protocol" :xs="24" :lg="12" :xxl="8">
          <a-card size="small" class="protocol-access__card">
            <template #title>
              <span class="protocol-access__name">{{ item.protocolName }}</span>
              <a-tag :color="item.available ? 'success' : 'default'" class="protocol-access__state">
                {{
                  item.available
                    ? t('video.sip.protocols.available')
                    : t('video.sip.protocols.unavailable')
                }}
              </a-tag>
              <a-tag color="blue">
                {{
                  item.accessMode === 'LISTEN'
                    ? t('video.sip.protocols.modeListen')
                    : t('video.sip.protocols.modePull')
                }}
              </a-tag>
            </template>

            <a-alert
              v-if="!item.available && item.unavailableReason"
              type="warning"
              show-icon
              :message="item.unavailableReason"
              class="protocol-access__reason"
            />

            <a-descriptions :column="1" size="small" bordered>
              <a-descriptions-item
                v-for="ep in item.endpoints"
                :key="ep.name"
                :label="ep.name"
              >
                <div class="protocol-access__endpoint">
                  <a-typography-text copyable strong>{{ endpointText(ep) }}</a-typography-text>
                  <span class="protocol-access__purpose">{{ ep.purpose }}</span>
                </div>
              </a-descriptions-item>

              <a-descriptions-item v-if="item.adapter" :label="t('video.sip.protocols.adapter')">
                {{ item.adapter }}
              </a-descriptions-item>

              <a-descriptions-item :label="t('video.sip.protocols.capabilities')">
                <a-tag v-for="cap in capabilityTags(item)" :key="cap.key" :color="cap.on ? 'green' : 'default'">
                  {{ cap.label }}
                </a-tag>
              </a-descriptions-item>

              <a-descriptions-item
                v-if="item.mediaPath"
                :label="t('video.sip.protocols.mediaPath')"
              >
                {{ item.mediaPath }}
              </a-descriptions-item>

              <a-descriptions-item :label="t('video.sip.protocols.guidance')">
                {{ item.guidance }}
              </a-descriptions-item>

              <a-descriptions-item
                v-if="item.steps && item.steps.length"
                :label="t('video.sip.protocols.steps')"
              >
                <ol class="protocol-access__steps">
                  <li v-for="(step, index) in item.steps" :key="index">{{ step }}</li>
                </ol>
              </a-descriptions-item>
            </a-descriptions>
          </a-card>
        </a-col>
      </a-row>
    </a-spin>
  </div>
</template>

<script lang="ts" setup>
  import { onMounted, ref } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { list } from '/@/api/video/sip/protocol';
  import type { ProtocolAccessResultVO, ProtocolEndpoint } from '/@/api/video/sip/protocol';

  const { t } = useI18n();
  const { createMessage } = useMessage();

  const protocols = ref<ProtocolAccessResultVO[]>([]);
  const loading = ref(false);

  /** 端点展示：没配对外地址时只给端口，不编造一个 IP 让用户照着填。 */
  function endpointText(endpoint: ProtocolEndpoint) {
    if (endpoint.address) {
      return `${endpoint.address}:${endpoint.port}`;
    }
    return String(endpoint.port ?? '');
  }

  function capabilityTags(item: ProtocolAccessResultVO) {
    const caps = item.capabilities || ({} as ProtocolAccessResultVO['capabilities']);
    return [
      { key: 'realPlay', label: t('video.sip.protocols.capRealPlay'), on: !!caps.realPlay },
      { key: 'playback', label: t('video.sip.protocols.capPlayback'), on: !!caps.playback },
      { key: 'ptz', label: t('video.sip.protocols.capPtz'), on: !!caps.ptz },
      { key: 'broadcast', label: t('video.sip.protocols.capBroadcast'), on: !!caps.broadcast },
    ];
  }

  async function load() {
    loading.value = true;
    try {
      protocols.value = (await list()) || [];
    } catch (e: any) {
      createMessage.error(e?.message || t('video.sip.protocols.loadFailed'));
    } finally {
      loading.value = false;
    }
  }

  onMounted(load);
</script>

<style lang="less" scoped>
// 步骤是接入流程的顺序说明，序号必须可见，所以不能沿用全局清掉 list-style 的重置
.protocol-access__steps {
  margin: 0;
  padding-left: 18px;
  list-style: decimal outside;

  li {
    margin-bottom: 2px;
    line-height: 1.6;
  }

  li:last-child {
    margin-bottom: 0;
  }
}

  .protocol-access {
    padding: 16px;

    &__hint {
      margin-bottom: 16px;
    }

    &__name {
      font-weight: 600;
      margin-right: 8px;
    }

    &__state {
      margin-right: 4px;
    }

    &__reason {
      margin-bottom: 12px;
    }

    &__endpoint {
      display: flex;
      flex-direction: column;
      gap: 2px;
    }

    &__purpose {
      color: rgba(0, 0, 0, 0.45);
      font-size: 12px;
    }
  }
</style>
