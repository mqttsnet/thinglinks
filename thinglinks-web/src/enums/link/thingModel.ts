/**
 * 物模型属性的量纲约定。
 *
 * 属性/命令下发参数/命令响应参数三处表单各自维护过一份，条件还不一致
 * （maxlength 有的判 ['string','DateTime']、有的只判 ['string']），
 * 收敛到这里，避免再漂。
 */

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
  { label: '%（百分比）', value: '%', group: '通用' },
  { label: '次', value: '次', group: '通用' },

  { label: '℃（摄氏度）', value: '℃', group: '温度' },
  { label: 'K（开尔文）', value: 'K', group: '温度' },

  { label: 'V（伏特）', value: 'V', group: '电' },
  { label: 'mV（毫伏）', value: 'mV', group: '电' },
  { label: 'A（安培）', value: 'A', group: '电' },
  { label: 'mA（毫安）', value: 'mA', group: '电' },
  { label: 'W（瓦特）', value: 'W', group: '电' },
  { label: 'kW（千瓦）', value: 'kW', group: '电' },
  { label: 'kWh（千瓦时）', value: 'kWh', group: '电' },
  { label: 'Hz（赫兹）', value: 'Hz', group: '电' },

  { label: 'Pa（帕斯卡）', value: 'Pa', group: '压力' },
  { label: 'kPa（千帕）', value: 'kPa', group: '压力' },
  { label: 'MPa（兆帕）', value: 'MPa', group: '压力' },
  { label: 'bar（巴）', value: 'bar', group: '压力' },

  { label: 'mm（毫米）', value: 'mm', group: '长度' },
  { label: 'cm（厘米）', value: 'cm', group: '长度' },
  { label: 'm（米）', value: 'm', group: '长度' },
  { label: 'km（千米）', value: 'km', group: '长度' },

  { label: 'g（克）', value: 'g', group: '质量' },
  { label: 'kg（千克）', value: 'kg', group: '质量' },
  { label: 't（吨）', value: 't', group: '质量' },

  { label: 'ms（毫秒）', value: 'ms', group: '时间' },
  { label: 's（秒）', value: 's', group: '时间' },
  { label: 'min（分钟）', value: 'min', group: '时间' },
  { label: 'h（小时）', value: 'h', group: '时间' },

  { label: 'dBm（信号强度）', value: 'dBm', group: '信号' },
  { label: 'dB（分贝）', value: 'dB', group: '信号' },

  { label: 'L（升）', value: 'L', group: '容积与流量' },
  { label: 'mL（毫升）', value: 'mL', group: '容积与流量' },
  { label: 'm³（立方米）', value: 'm³', group: '容积与流量' },
  { label: 'm³/h（立方米每小时）', value: 'm³/h', group: '容积与流量' },

  { label: 'lux（照度）', value: 'lux', group: '环境' },
  { label: 'ppm（百万分比）', value: 'ppm', group: '环境' },
  { label: 'μg/m³（微克每立方米）', value: 'μg/m³', group: '环境' },
  { label: 'rpm（转每分）', value: 'rpm', group: '环境' },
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
