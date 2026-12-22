<template>
  <div class="mcp-cred">
    <Alert type="info" show-icon :message="t('thinglinks.profile.mcpCredential.tip')" />

    <!-- 头部：标题 + 新建 -->
    <div class="mcp-cred__header">
      <span class="mcp-cred__title">{{ t('thinglinks.profile.mcpCredential.title') }}</span>
      <a-button type="primary" preIcon="ant-design:plus-outlined" @click="handleAdd">
        {{ t('thinglinks.profile.mcpCredential.create') }}
      </a-button>
    </div>

    <a-spin :spinning="loading">
      <!-- 卡片网格 -->
      <a-row v-if="dataSource.length > 0" :gutter="[24, 12]">
        <a-col
          v-for="record in dataSource"
          :key="record.id"
          :xs="24"
          :sm="24"
          :md="12"
          :lg="12"
          :xl="8"
        >
          <div class="mcp-card">
            <div class="mcp-card__name-row">
              <a-tooltip placement="top" :title="record.name">
                <div class="mcp-card__name">{{ record.name }}</div>
              </a-tooltip>
              <span :class="['mcp-card__status', record.status ? 'is-on' : 'is-off']">
                {{
                  record.status
                    ? t('thinglinks.profile.mcpCredential.enabled')
                    : t('thinglinks.profile.mcpCredential.disabled')
                }}
              </span>
            </div>

            <div class="mcp-card__field">
              <div class="mcp-card__label">{{ t('thinglinks.profile.mcpCredential.keyMask') }}</div>
              <div class="mcp-card__value mcp-card__value--code">{{ record.keyMask }}</div>
            </div>
            <div class="mcp-card__field">
              <div class="mcp-card__label">{{
                t('thinglinks.profile.mcpCredential.expireTime')
              }}</div>
              <div class="mcp-card__value">
                {{ record.expireTime || t('thinglinks.profile.mcpCredential.neverExpire') }}
              </div>
            </div>
            <div class="mcp-card__field">
              <div class="mcp-card__label">{{ t('thinglinks.profile.mcpCredential.scope') }}</div>
              <div class="mcp-card__value">{{ scopeText(record.scope) }}</div>
            </div>
            <div class="mcp-card__field">
              <div class="mcp-card__label">{{
                t('thinglinks.profile.mcpCredential.lastUsed')
              }}</div>
              <div class="mcp-card__value" :title="record.lastUsedIp">
                {{ record.lastUsedTime || '-' }}
                <span v-if="record.lastUsedIp">（{{ record.lastUsedIp }}）</span>
              </div>
            </div>

            <div class="mcp-card__actions">
              <a-tooltip placement="top" :title="t('thinglinks.profile.mcpCredential.view')">
                <div class="mcp-card__action-btn" @click="handleView(record)">
                  <Icon icon="ant-design:eye-outlined" :size="16" />
                </div>
              </a-tooltip>
              <a-tooltip placement="top" :title="t('common.title.edit')">
                <div class="mcp-card__action-btn" @click="handleEdit(record)">
                  <Icon icon="ant-design:edit-outlined" :size="16" />
                </div>
              </a-tooltip>
              <a-tooltip
                placement="top"
                :title="
                  record.status
                    ? t('thinglinks.profile.mcpCredential.disable')
                    : t('thinglinks.profile.mcpCredential.enable')
                "
              >
                <div
                  :class="[
                    'mcp-card__action-btn',
                    record.status
                      ? 'mcp-card__action-btn--warning'
                      : 'mcp-card__action-btn--success',
                  ]"
                  @click="toggleStatus(record)"
                >
                  <Icon
                    :icon="
                      record.status
                        ? 'ant-design:stop-outlined'
                        : 'ant-design:check-circle-outlined'
                    "
                    :size="16"
                  />
                </div>
              </a-tooltip>
              <a-popconfirm
                :title="t('thinglinks.profile.mcpCredential.deleteConfirm')"
                @confirm="handleDelete(record)"
              >
                <a-tooltip placement="top" :title="t('common.delText')">
                  <div class="mcp-card__action-btn mcp-card__action-btn--error">
                    <Icon icon="ant-design:delete-outlined" :size="16" />
                  </div>
                </a-tooltip>
              </a-popconfirm>
            </div>
          </div>
        </a-col>
      </a-row>

      <a-empty v-else-if="!loading" :description="t('thinglinks.profile.mcpCredential.empty')" />
    </a-spin>

    <McpCredentialModal @register="registerModal" @success="loadData" @created="onCreated" />

    <!-- 查看 / 新建成功，两处共用同一份凭证展示 -->
    <a-modal
      v-model:visible="credentialVisible"
      wrapClassName="mcp-cred-wrap"
      :title="credentialTitle"
      :width="700"
      :mask-closable="false"
      :keyboard="false"
      :cancel-button-props="{ style: { display: 'none' } }"
      :ok-text="t('common.closeText')"
      @ok="credentialVisible = false"
    >
      <Alert
        v-if="justCreated"
        type="warning"
        show-icon
        :message="t('thinglinks.profile.mcpCredential.keepSafe')"
      />

      <div class="mcp-cred__card">
        <div class="mcp-cred__block-title">{{
          t('thinglinks.profile.mcpCredential.credential')
        }}</div>
        <div class="mcp-cred__code">
          <code>{{ currentCredential }}</code>
          <a-tooltip :title="t('common.title.copy')">
            <div class="mcp-cred__copy" @click="handleCopy(currentCredential)">
              <CopyOutlined />
            </div>
          </a-tooltip>
        </div>
      </div>

      <div class="mcp-cred__card">
        <div class="mcp-cred__block-title">{{ t('thinglinks.profile.mcpCredential.config') }}</div>
        <a-tabs v-model:activeKey="configTab" size="small">
          <a-tab-pane key="file" :tab="t('thinglinks.profile.mcpCredential.configFile')">
            <div class="mcp-cred__config-tip">{{
              t('thinglinks.profile.mcpCredential.configFileTip')
            }}</div>
            <div class="mcp-cred__code">
              <pre>{{ fileConfigDisplay }}</pre>
              <a-tooltip :title="t('common.title.copy')">
                <div class="mcp-cred__copy" @click="handleCopy(fileConfigDisplay)">
                  <CopyOutlined />
                </div>
              </a-tooltip>
            </div>
          </a-tab-pane>
          <a-tab-pane key="entry" :tab="t('thinglinks.profile.mcpCredential.configEntry')">
            <div class="mcp-cred__config-tip">{{
              t('thinglinks.profile.mcpCredential.configEntryTip')
            }}</div>
            <div class="mcp-cred__code">
              <pre>{{ entryConfigDisplay }}</pre>
              <a-tooltip :title="t('common.title.copy')">
                <div class="mcp-cred__copy" @click="handleCopy(entryConfigDisplay)">
                  <CopyOutlined />
                </div>
              </a-tooltip>
            </div>
          </a-tab-pane>
        </a-tabs>
      </div>
    </a-modal>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, ref } from 'vue';
  import { Alert } from 'ant-design-vue';
  import { CopyOutlined } from '@ant-design/icons-vue';
  import { Icon } from '/@/components/Icon';
  import { useModal } from '/@/components/Modal';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { copyTextToClipboard } from '/@/hooks/web/useCopyToClipboard';
  import { loadScopeOptions, scopeOptions, SCOPE_ALL } from './mcpCredential.data';
  import { ActionEnum } from '/@/enums/commonEnum';
  import McpCredentialModal from './McpCredentialModal.vue';
  import { detail, list, remove, updateStatus } from '/@/api/basic/system/defMcpCredential';
  import type {
    DefMcpCredentialCreateResultVO,
    DefMcpCredentialResultVO,
  } from '/@/api/basic/system/model/defMcpCredentialModel';

  const { t } = useI18n();
  const { createMessage } = useMessage();
  const [registerModal, { openModal }] = useModal();

  const loading = ref(false);
  const dataSource = ref<DefMcpCredentialResultVO[]>([]);

  const credentialVisible = ref(false);
  const currentCredential = ref('');
  // 两种形态由后端分别下发：外层带 mcpServers 的配置文件形态，和只有服务器本身的单条目形态
  const currentConfig = ref('');
  const currentServerEntry = ref('');
  const configTab = ref('file');
  const justCreated = ref(false);

  const credentialTitle = computed(() =>
    justCreated.value
      ? t('thinglinks.profile.mcpCredential.createdTitle')
      : t('thinglinks.profile.mcpCredential.viewTitle'),
  );

  /**
   * 配置内容由后端下发，此处只做缩进：访问地址取自网关配置，
   * 前端页面域名与网关并不是同一个（开发态连端口都不同）
   */
  function prettyJson(raw: string) {
    if (!raw) {
      return '';
    }
    try {
      return JSON.stringify(JSON.parse(raw), null, 2);
    } catch {
      return raw;
    }
  }

  const fileConfigDisplay = computed(() => prettyJson(currentConfig.value));
  const entryConfigDisplay = computed(() => prettyJson(currentServerEntry.value));

  function handleCopy(text: string) {
    if (!text) {
      return;
    }
    if (copyTextToClipboard(text)) {
      createMessage.success(t('common.tips.copySuccess'));
    } else {
      createMessage.warning(t('common.tips.copyFail'));
    }
  }

  async function loadData() {
    await loadScopeOptions();
    loading.value = true;
    try {
      dataSource.value = await list();
    } finally {
      loading.value = false;
    }
  }

  function handleAdd() {
    openModal(true, { type: ActionEnum.ADD });
  }

  /**
   * 把库里的作用域译成人话。
   *
   * <p>取不到展示名时原样显示码而不是跳过：那种情况说明后端加了新能力域、
   * 而选项接口还没返回它，显示原始码至少能让人看出「多了一个不认识的东西」，
   * 悄悄少显示一项只会让人以为凭证的权限比实际小。
   */
  function scopeText(scope?: string) {
    if (!scope || scope === SCOPE_ALL) {
      return t('thinglinks.profile.mcpCredential.scopeAll');
    }
    return scope
      .split(',')
      .map((code) => scopeOptions.value.find((item) => item.value === code)?.label ?? code)
      .join(t('thinglinks.profile.mcpCredential.scopeSeparator'));
  }

  function handleEdit(record: DefMcpCredentialResultVO) {
    openModal(true, { type: ActionEnum.EDIT, record });
  }

  /**
   * 新建成功后立即展示明文，此后只能通过查看重新获取
   */
  function onCreated(created: DefMcpCredentialCreateResultVO) {
    currentCredential.value = created.credential ?? '';
    currentConfig.value = created.clientConfig ?? '';
    currentServerEntry.value = created.serverEntryConfig ?? '';
    configTab.value = 'file';
    justCreated.value = true;
    credentialVisible.value = true;
  }

  /**
   * 明文单独取，不随列表下发
   */
  async function handleView(record: DefMcpCredentialResultVO) {
    const data = await detail(record.id!);
    currentCredential.value = data.credential ?? '';
    currentConfig.value = data.clientConfig ?? '';
    currentServerEntry.value = data.serverEntryConfig ?? '';
    configTab.value = 'file';
    justCreated.value = false;
    credentialVisible.value = true;
  }

  async function toggleStatus(record: DefMcpCredentialResultVO) {
    await updateStatus(record.id!, !record.status);
    createMessage.success(t('common.tips.updateSuccess'));
    await loadData();
  }

  async function handleDelete(record: DefMcpCredentialResultVO) {
    await remove(record.id!);
    createMessage.success(t('common.tips.deleteSuccess'));
    await loadData();
  }

  onMounted(loadData);
</script>

<style lang="less" scoped>
  .mcp-cred {
    &__header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 8px;
      margin: 20px 0;
    }

    &__title {
      font-weight: 600;
      font-size: 17px;
      color: @text-color-base;
    }

    &__block-title {
      margin: 16px 0 4px;
      font-weight: 500;
      color: @text-color-base;
    }

    &__config-tip {
      margin-bottom: 8px;
      font-size: 12px;
      color: @text-color-help-dark;
    }

    &__config {
      margin: 0;
      padding: 12px;
      background-color: @component-background;
      border: 1px solid @border-color-base;
      border-radius: 8px;
      white-space: pre-wrap;
      word-break: break-word;
    }
  }

  .mcp-card {
    display: flex;
    flex-direction: column;
    position: relative;
    background: @component-background;
    border: none;
    padding: 20px;
    border-radius: 16px;
    height: 100%;
    overflow: hidden;
    transition: all 0.25s ease;
    box-shadow: 0 1px 4px fade(@text-color-base, 4%), 0 2px 12px fade(@text-color-base, 3%);

    &:hover {
      transform: translateY(-2px);
      box-shadow: 0 4px 16px fade(@text-color-base, 8%), 0 8px 24px fade(@text-color-base, 4%);
    }

    &__name-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      margin-bottom: 12px;
    }

    &__name {
      font-weight: 600;
      font-size: 15px;
      color: @text-color-base;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      line-height: 1.4;
    }

    &__status {
      flex-shrink: 0;
      font-size: 12px;
      padding: 1px 8px;
      border-radius: 10px;

      &.is-on {
        color: @button-success-color;
        background-color: fade(@button-success-color, 10%);
      }

      &.is-off {
        color: @text-color-help-dark;
        background-color: fade(@text-color-help-dark, 10%);
      }
    }

    &__field {
      margin-bottom: 6px;
      overflow: hidden;
    }

    &__label {
      font-size: 11px;
      color: @text-color-help-dark;
      white-space: nowrap;
      text-transform: uppercase;
      letter-spacing: 0.3px;
      margin-bottom: 1px;
    }

    &__value {
      text-overflow: ellipsis;
      overflow: hidden;
      white-space: nowrap;
      font-size: 13px;
      color: @text-color-secondary;
      font-weight: 500;

      &--code {
        font-family: Menlo, Monaco, Consolas, monospace;
      }
    }

    &__actions {
      display: flex;
      gap: 4px;
      margin-top: auto;
      padding-top: 12px;
    }

    &__action-btn {
      cursor: pointer;
      color: @text-color-secondary;
      display: flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
      width: 30px;
      height: 30px;
      border-radius: 8px;
      transition: all 0.2s ease;

      &:hover {
        color: @primary-color;
        background-color: #f5f7fa;
      }

      &--success {
        color: @button-success-color;
      }

      &--warning {
        color: @button-warn-color;
      }

      &--error {
        color: @button-error-color;
      }
    }
  }
</style>
