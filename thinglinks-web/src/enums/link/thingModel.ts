/**
 * 物模型属性的量纲约定。
 *
 * 属性/命令下发参数/命令响应参数三处表单各自维护过一份，条件还不一致
 * （maxlength 有的判 ['string','DateTime']、有的只判 ['string']），
 * 收敛到这里，避免再漂。
 */

import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();

/** 有量纲语义的数据类型：只有数值才谈得上单位与量程 */
export const NUMERIC_DATATYPES = ['int', 'decimal'];

/** 有长度语义的数据类型 */
export const LENGTH_DATATYPES = ['string', 'DateTime', 'jsonObject'];

/** 有枚举语义的数据类型 */
export const ENUM_DATATYPES = ['string'];

/**
 * 常用单位。做成可搜索的下拉而不是自由文本，是因为自由文本下
 * ℃ / 摄氏度 / C 会并存，量纲比对直接失效。
 *
 * 这里只保证常用的那批写法统一，冷门单位仍可自由输入（见下面的 unitInputProps）。
 *
 * 没有单位的属性（计数、状态码、序号）**直接留空**，不要填「个」「无」「-」。
 * 曾考虑用一个「无量纲」哨兵值把「没人填过」和「确认过没有」区分开，
 * 但那要求每一处读 unit 的地方都认识这个特例——为一个区分让全链路背特例不划算。
 */
export const COMMON_UNITS: { label: string; value: string; group: string }[] = [
  {
    label: t('iot.link.productProperty.productProperty.units.percent'),
    value: '%',
    group: t('iot.link.productProperty.productProperty.unitGroups.common'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.times'),
    // i18n-ignore: value 是存库的单位值
    value: '次',
    group: t('iot.link.productProperty.productProperty.unitGroups.common'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.celsius'),
    value: '℃',
    group: t('iot.link.productProperty.productProperty.unitGroups.temperature'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.kelvin'),
    value: 'K',
    group: t('iot.link.productProperty.productProperty.unitGroups.temperature'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.volt'),
    value: 'V',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.millivolt'),
    value: 'mV',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.ampere'),
    value: 'A',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.milliampere'),
    value: 'mA',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.watt'),
    value: 'W',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.kilowatt'),
    value: 'kW',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.kilowattHour'),
    value: 'kWh',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.hertz'),
    value: 'Hz',
    group: t('iot.link.productProperty.productProperty.unitGroups.electricity'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.pascal'),
    value: 'Pa',
    group: t('iot.link.productProperty.productProperty.unitGroups.pressure'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.kilopascal'),
    value: 'kPa',
    group: t('iot.link.productProperty.productProperty.unitGroups.pressure'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.megapascal'),
    value: 'MPa',
    group: t('iot.link.productProperty.productProperty.unitGroups.pressure'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.bar'),
    value: 'bar',
    group: t('iot.link.productProperty.productProperty.unitGroups.pressure'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.millimeter'),
    value: 'mm',
    group: t('iot.link.productProperty.productProperty.unitGroups.length'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.centimeter'),
    value: 'cm',
    group: t('iot.link.productProperty.productProperty.unitGroups.length'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.meter'),
    value: 'm',
    group: t('iot.link.productProperty.productProperty.unitGroups.length'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.kilometer'),
    value: 'km',
    group: t('iot.link.productProperty.productProperty.unitGroups.length'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.gram'),
    value: 'g',
    group: t('iot.link.productProperty.productProperty.unitGroups.mass'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.kilogram'),
    value: 'kg',
    group: t('iot.link.productProperty.productProperty.unitGroups.mass'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.ton'),
    value: 't',
    group: t('iot.link.productProperty.productProperty.unitGroups.mass'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.millisecond'),
    value: 'ms',
    group: t('iot.link.productProperty.productProperty.unitGroups.time'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.second'),
    value: 's',
    group: t('iot.link.productProperty.productProperty.unitGroups.time'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.minute'),
    value: 'min',
    group: t('iot.link.productProperty.productProperty.unitGroups.time'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.hour'),
    value: 'h',
    group: t('iot.link.productProperty.productProperty.unitGroups.time'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.dbm'),
    value: 'dBm',
    group: t('iot.link.productProperty.productProperty.unitGroups.signal'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.decibel'),
    value: 'dB',
    group: t('iot.link.productProperty.productProperty.unitGroups.signal'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.liter'),
    value: 'L',
    group: t('iot.link.productProperty.productProperty.unitGroups.volume'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.milliliter'),
    value: 'mL',
    group: t('iot.link.productProperty.productProperty.unitGroups.volume'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.cubicMeter'),
    value: 'm³',
    group: t('iot.link.productProperty.productProperty.unitGroups.volume'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.cubicMeterPerHour'),
    value: 'm³/h',
    group: t('iot.link.productProperty.productProperty.unitGroups.volume'),
  },

  {
    label: t('iot.link.productProperty.productProperty.units.lux'),
    value: 'lux',
    group: t('iot.link.productProperty.productProperty.unitGroups.environment'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.ppm'),
    value: 'ppm',
    group: t('iot.link.productProperty.productProperty.unitGroups.environment'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.microgramPerCubicMeter'),
    value: 'μg/m³',
    group: t('iot.link.productProperty.productProperty.unitGroups.environment'),
  },
  {
    label: t('iot.link.productProperty.productProperty.units.rpm'),
    value: 'rpm',
    group: t('iot.link.productProperty.productProperty.unitGroups.environment'),
  },
];

/** 是否数值类型：单位与量程只对它有意义 */
export const isNumericDatatype = (datatype?: string) =>
  !!datatype && NUMERIC_DATATYPES.includes(datatype);

/**
 * 单位输入的 componentProps。
 *
 * <p>用 AutoComplete 而不是 Select：现网已有 32 种单位，其中 15 种不在下面这张表里
 * （`°C` `摄氏度` `%RH` `μS/cm` `GJ` `km/h` `lqi` …）。用 Select 的话，
 * 编辑这些属性时值匹配不上选项，保存会把单位清掉——**建议列表不该以丢数据为代价**。
 *
 * <p>AutoComplete 单值、可自由输入、带建议：既保住存量，又把新录入引导到统一写法上。
 */
export const unitInputProps = (keyword?: string) => ({
  options: COMMON_UNITS.filter(
    ({ label, value }) =>
      !keyword || label.includes(keyword) || value.toLowerCase().includes(keyword.toLowerCase()),
  ).map(({ label, value }) => ({ label, value })),
  allowClear: true,
  filterOption: (input: string, option: { label: string; value: string }) =>
    option.label.includes(input) || option.value.toLowerCase().includes(input.toLowerCase()),
  getPopupContainer: () => document.body,
});
