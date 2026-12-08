/**
 * 登录记录与操作日志。
 *
 * <p>规划：{@code get_my_login_history}、{@code get_my_recent_operations}。
 *
 * <p>{@code BaseOperationLog} 是平台上唯一能回溯配置变更的数据源。日志按租户持续累积无上限，
 * 相关工具须强制时间窗与条数上限，并在命中上限时显式返回截断标记与实际总数。
 *
 * <p>限定本人记录；查他人日志属跨用户读取，须自行判权。
 *
 * <p>base 侧无对外 facade，本包能力均需新增 inner 接口。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.platform.log;
