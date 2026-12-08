/**
 * 平台基础能力：身份、租户、组织、日志。
 *
 * <p>均以凭证持有人为中心，身份取自 {@code ContextUtil}，不接受调用方传参。
 *
 * <p>账号、租户、应用在默认库（system 域），员工、组织、日志在租户库（base 域）。
 * 租户库的选择由数据源切换自动完成，不需要显式传租户参数。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.platform;
