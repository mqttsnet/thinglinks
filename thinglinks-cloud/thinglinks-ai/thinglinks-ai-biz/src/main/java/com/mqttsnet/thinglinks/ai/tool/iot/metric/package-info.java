/**
 * 时序数据查询与统计聚合。
 *
 * <p>三个工具：{@code query_timeseries}（这段时间怎么变的）、
 * {@code get_metric_stats}（这段时间整体什么水平）、
 * {@code compare_across_devices}（同一属性在多台设备间谁高谁低）。
 * 三者的入参转换共用 {@code TimeseriesToolSupport}——各写各的话，同一句话在不同工具上会
 * 一个成功一个报格式错，而模型看不出这是工具差异，只会认为数据有问题。
 *
 * <p><b>区间统计不是「把降采样序列再平均一次」。</b>原因是：
 * TDengine 会跳过没有数据的窗口，各窗口点数不同，对窗口 {@code avg} 求平均得到的是
 * 「均值的均值」，且没有任何迹象能看出这个数是错的。所以 tds 侧另有一条不分窗的区间聚合 SQL。
 *
 * <p><b>跨设备聚合按 {@code tbname} 伪列分组，不用 tag。</b>建超级表时 tag 名被拼成了
 * {@code device_identificaiton}，写入路径因为只传标签值（不带列名）而躲过，读路径没有这个豁免。
 *
 * <p><b>超表与子表名的推导不在本包。</b>最初设想放在这里，勘察后改掉了：它由
 * 「设备绑定版本 → 超级表 → 子表」三跳组成，每一跳都依赖 link 内部的版本路由规则
 * （灰度时 {@code device.boundProductVersionNo} ≠ {@code product.activeVersionNo}），
 * 复制过来必然随版本策略变更而失效，且失效方式是「读到一张空表」而不是报错。
 * 现由 link 的 {@code /inner/mcp/device/queryTimeseries} 承担，
 * 本包只做时间格式转换、上限拦截与返回值裁剪。
 *
 * <p>降采样在 TDengine 内用原生 {@code INTERVAL} 完成，窗口由 link 按跨度推出。
 * 工具层不得把原始点拉回本服务再抽稀，也不得把窗口大小开放给模型指定——
 * 后者会产生「区间尾部被截断却看不出来」的结果，比降采样误导得多。
 *
 * <p>{@code TdsFacade} 中仅 {@code getDataInRangeOrLastRecord}、
 * {@code queryDownsampledRange} 与 {@code describeSuperOrSubTable} 为只读，其余禁止包装。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.iot.metric;
