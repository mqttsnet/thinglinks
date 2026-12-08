/**
 * 可视化大屏（组态）项目。
 *
 * <p>两个工具：{@code list_view_projects}（有哪些大屏）与 {@code get_view_project}
 * （某个大屏的画布构成与数据源）。
 *
 * <p><b>画布 JSON 原文永远不进本包。</b>它通常有 5 万~10 万字符，一个项目就能顶爆调用方的上下文，
 * 而其中绝大部分是坐标、配色、动画参数——对「这个大屏在展示什么」毫无帮助。
 * 解析成结构摘要这件事放在 view 侧的 {@code ViewProjectMcpConverter}，
 * 与其它域的 Converter 模式一致：裁剪集中一处，两条部署路径共用。
 *
 * <p><b>画布里没有设备绑定字段</b>，这一点核对过：componentList 的每个组件只有 chartConfig
 * （样式与类型）和 request（数据源）。所以「哪个大屏在看这台设备」这个问题，
 * 本包只能给到数据源接口地址，答不到设备维度——不要从组件标题里猜设备。
 *
 * <p>只读。大屏的增删改由控制台负责，本服务不开放。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
package com.mqttsnet.thinglinks.ai.tool.iot.view;
