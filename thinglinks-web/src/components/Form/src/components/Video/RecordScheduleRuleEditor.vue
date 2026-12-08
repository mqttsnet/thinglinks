<template>
  <div class="record-schedule-rule">
    <a-radio-group v-model:value="ruleType" :disabled="isDisabled" @change="emitRule">
      <a-radio-button value="always">{{
        t('video.record.plan.scheduleEditor.always')
      }}</a-radio-button>
      <a-radio-button value="weekly">{{
        t('video.record.plan.scheduleEditor.weekly')
      }}</a-radio-button>
    </a-radio-group>

    <div v-if="ruleType === 'weekly'" class="record-schedule-rule__weekly">
      <a-checkbox-group
        v-model:value="days"
        :options="dayOptions"
        :disabled="isDisabled"
        @change="emitRule"
      />
      <div class="record-schedule-rule__time">
        <a-time-picker
          v-model:value="startTime"
          value-format="HH:mm:ss"
          format="HH:mm:ss"
          :allow-clear="false"
          :disabled="isDisabled"
          @change="emitRule"
        />
        <span class="record-schedule-rule__sep">~</span>
        <a-time-picker
          v-model:value="endTime"
          value-format="HH:mm:ss"
          format="HH:mm:ss"
          :allow-clear="false"
          :disabled="isDisabled"
          @change="emitRule"
        />
      </div>
      <div class="record-schedule-rule__tip">{{ summary }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';

  const props = defineProps({
    /** v-model 绑定值：后端 scheduleRule 的 JSON 原文 */
    value: { type: String, default: '' },
    disabled: { type: Boolean, default: false },
    readonly: { type: Boolean, default: false },
  });

  const emit = defineEmits(['change', 'update:value']);

  const { t } = useI18n();

  const DEFAULT_START = '00:00:00';
  const DEFAULT_END = '23:59:59';

  const ruleType = ref<'always' | 'weekly'>('always');
  const days = ref<number[]>([1, 2, 3, 4, 5]);
  const startTime = ref<string>('08:00:00');
  const endTime = ref<string>('18:00:00');

  const isDisabled = computed(() => props.disabled || props.readonly);

  // 后端按 DayOfWeek#getValue 判定：1=周一 … 7=周日，顺序不能改
  const dayOptions = computed(() => [
    { label: t('video.record.plan.scheduleEditor.mon'), value: 1 },
    { label: t('video.record.plan.scheduleEditor.tue'), value: 2 },
    { label: t('video.record.plan.scheduleEditor.wed'), value: 3 },
    { label: t('video.record.plan.scheduleEditor.thu'), value: 4 },
    { label: t('video.record.plan.scheduleEditor.fri'), value: 5 },
    { label: t('video.record.plan.scheduleEditor.sat'), value: 6 },
    { label: t('video.record.plan.scheduleEditor.sun'), value: 7 },
  ]);

  const summary = computed(() => {
    if (!days.value.length) return t('video.record.plan.scheduleEditor.noDayTip');
    // 结束早于开始表示跨天，后端按 "不早于开始 或 不晚于结束" 判定
    if (endTime.value < startTime.value) {
      return t('video.record.plan.scheduleEditor.crossDayTip');
    }
    return '';
  });

  /** 解析后端存的 JSON；解析不了就退回全天，不让界面卡在半截状态 */
  function parse(raw: string) {
    if (!raw || !raw.trim()) {
      ruleType.value = 'always';
      return;
    }
    try {
      const rule = JSON.parse(raw);
      if (rule?.type === 'weekly') {
        ruleType.value = 'weekly';
        days.value = Array.isArray(rule.days) ? rule.days.map(Number).filter(Boolean) : [];
        startTime.value = rule.startTime || DEFAULT_START;
        endTime.value = rule.endTime || DEFAULT_END;
        return;
      }
      ruleType.value = 'always';
    } catch (_) {
      ruleType.value = 'always';
    }
  }

  function emitRule() {
    const rule =
      ruleType.value === 'weekly'
        ? {
            type: 'weekly',
            days: [...days.value].sort((a, b) => a - b),
            startTime: startTime.value || DEFAULT_START,
            endTime: endTime.value || DEFAULT_END,
          }
        : { type: 'always' };
    const json = JSON.stringify(rule);
    emit('update:value', json);
    emit('change', json);
  }

  // 编辑弹窗是先挂载、后 setFieldsValue，必须监听回填
  watch(() => props.value, parse, { immediate: true });
</script>

<style lang="less" scoped>
  .record-schedule-rule {
    &__weekly {
      margin-top: 12px;
    }

    &__time {
      display: flex;
      align-items: center;
      margin-top: 12px;
    }

    &__sep {
      margin: 0 8px;
      color: #8c97a5;
    }

    &__tip {
      margin-top: 8px;
      color: #ffae1f;
      font-size: 12px;
      line-height: 18px;
    }
  }
</style>
