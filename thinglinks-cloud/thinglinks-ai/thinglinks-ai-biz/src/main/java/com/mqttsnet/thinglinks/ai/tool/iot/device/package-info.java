/**
 * 产品、设备、物模型与设备影子。
 *
 * <p>规划：{@code get_thing_model}、{@code get_device}、{@code get_device_shadow}、
 * {@code list_devices}、{@code get_device_command_history}。
 *
 * <p>可直接包装（确认为 inner 形态后）：
 * {@code ProductOpenInnerFacade#getProductThingModelByNorthbound} /
 * {@code #getProductDetailByNorthbound}、
 * {@code DeviceOpenInnerFacade#getDeviceDetailByNorthbound} /
 * {@code #queryDeviceShadowByNorthbound}。
 * 设备列表与命令历史需先确认 link 侧是否已有。
 *
 * <p>{@code DeviceCommandFacade} 禁止包装。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.iot.device;
