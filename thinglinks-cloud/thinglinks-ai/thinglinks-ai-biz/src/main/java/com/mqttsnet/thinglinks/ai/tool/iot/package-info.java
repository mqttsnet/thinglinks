/**
 * 物联网能力：设备、规则、时序。
 *
 * <p>物模型带 datatype / unit / min / max / step / enumlist / method，是模型判断取值是否荒谬的
 * 唯一依据，设备类工具应尽量一并给出。
 *
 * <p>本域返回的数据量远大于平台域，每个工具都要先确定最坏情况的返回规模。
 *
 * <p>禁止包装：{@code DeviceCommandFacade}（设备下发）、{@code RuleOpenInnerFacade} 的
 * {@code executeScript} / {@code executeScriptContent}（Groovy 执行）、
 * {@code TdsFacade} 的建库建表改列与写入方法。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.iot;
