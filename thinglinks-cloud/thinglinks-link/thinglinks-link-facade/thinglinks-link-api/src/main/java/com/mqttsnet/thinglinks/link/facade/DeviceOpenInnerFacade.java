package com.mqttsnet.thinglinks.link.facade;

import java.util.List;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.device.entity.DeviceAction;
import com.mqttsnet.thinglinks.device.entity.DeviceCommand;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.save.DeviceActionSaveVO;
import com.mqttsnet.thinglinks.device.vo.save.DeviceCommandSaveVO;
import com.mqttsnet.thinglinks.device.vo.save.DeviceSaveVO;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.protocol.vo.param.DeviceCommandWrapperParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoAddSubDeviceParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoDeleteSubDeviceParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoDeviceDataReportParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoQueryDeviceParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoUpdateSubDeviceStatusParam;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceCommandResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.TopoAddDeviceResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.TopoDeviceOperationResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.TopoQueryDeviceResultVO;

/**
 * @program: thinglinks-cloud
 * @description: 设备-开放接口API
 * @author: ShiHuan Sun
 * @e-mainl: 13733918655@163.com
 * @date: 2023-05-06 12:35
 **/
public interface DeviceOpenInnerFacade {


    /**
     * 无条件更新设备连接状态.
     * <p>
     * 语义:**人为 / 后台 / 运维触发** 的状态变更(控制台踢线、xxl-job 探活补偿、批量运维、
     * 非事件驱动的 TCP / WS 老监听器等无上游 HLC 的场景).
     * 不带 event-time CAS 保护,直接覆盖 connect_status;不更新 {@code last_status_event_hlc},
     * 不影响后续上游事件的 CAS 单调写.
     *
     * @param clientIdentifier 客户端标识
     * @param connectionStatus 目标连接状态(0=OFFLINE, 1=ONLINE)
     * @return 写入是否成功
     */
    R<Boolean> updateDeviceConnectionStatus(String clientIdentifier, Integer connectionStatus);

    /**
     * 基于上游事件的连接状态变更 ── event-time LWW CAS.
     * <p>
     * 语义:**上游事件流驱动** 的状态变更(CONNECT/DISCONNECT/KICKED 等).
     * 仅当 {@code last_status_event_hlc < eventHlc} 时才覆盖,防止异步消费 / 乱序 /
     * 抖动重连导致状态回退;同时更新 {@code last_status_event_hlc} 作为下次 CAS 基准.
     *
     * @param clientIdentifier 客户端标识
     * @param connectionStatus 目标连接状态(由 actionType 推导)
     * @param eventHlc         上游因果时钟 HLC(必须 &gt; 0,否则调用方应跳过)
     * @return true=CAS 写入生效, false=过期事件被拒绝(DB 已有更新的 hlc)
     */
    R<Boolean> updateDeviceConnectionStatusByEvent(String clientIdentifier, Integer connectionStatus, Long eventHlc);


    /**
     * （MQTT）协议新增子设备档案
     *
     * @param topoAddSubDeviceParam 子设备参数
     * @return {@link TopoAddDeviceResultVO} 新增结果
     */
    R<TopoAddDeviceResultVO> saveSubDeviceByMqtt(TopoAddSubDeviceParam topoAddSubDeviceParam);


    /**
     * （HTTP）协议新增子设备档案
     *
     * @param topoAddSubDeviceParam 子设备参数
     * @return {@link TopoAddDeviceResultVO} 新增结果
     */
    R<TopoAddDeviceResultVO> saveSubDeviceByNorthbound(TopoAddSubDeviceParam topoAddSubDeviceParam);


    /**
     * MQTT协议修改子设备连接状态
     *
     * @param topoUpdateSubDeviceStatusParam 连接状态参数
     * @return {@link TopoDeviceOperationResultVO} 修改结果
     */
    R<TopoDeviceOperationResultVO> updateSubDeviceConnectStatusByMqtt(TopoUpdateSubDeviceStatusParam topoUpdateSubDeviceStatusParam);


    /**
     * 北向API-修改子设备连接状态
     *
     * @param topoUpdateSubDeviceStatusParam 连接状态参数
     * @return {@link TopoDeviceOperationResultVO} 修改结果
     */
    R<TopoDeviceOperationResultVO> updateSubDeviceConnectStatusByNorthbound(TopoUpdateSubDeviceStatusParam topoUpdateSubDeviceStatusParam);

    /**
     * MQTT协议删除子设备
     *
     * @param topoDeleteSubDeviceParam 删除参数
     * @return {@link TopoDeviceOperationResultVO} 修改结果
     */
    R<TopoDeviceOperationResultVO> deleteSubDeviceByMqtt(TopoDeleteSubDeviceParam topoDeleteSubDeviceParam);


    /**
     * 北向API-删除子设备
     *
     * @param topoDeleteSubDeviceParam 删除参数
     * @return {@link TopoDeviceOperationResultVO} 删除结果
     */
    R<TopoDeviceOperationResultVO> deleteSubDeviceByNorthbound(TopoDeleteSubDeviceParam topoDeleteSubDeviceParam);


    /**
     * MQTT协议数据上报
     *
     * @param topoDeviceDataReportParam 数据上报参数
     * @return {@link TopoDeviceOperationResultVO} 上报结果
     */
    R<TopoDeviceOperationResultVO> deviceDataReportByMqtt(TopoDeviceDataReportParam topoDeviceDataReportParam);

    /**
     * 北向API-设备数据上报
     *
     * @param topoDeviceDataReportParam 数据上报参数
     * @return {@link TopoDeviceOperationResultVO} 上报结果
     */
    R<TopoDeviceOperationResultVO> deviceDataReportByNorthbound(TopoDeviceDataReportParam topoDeviceDataReportParam);


    /**
     * 新增设备动作
     *
     * @param deviceActionSaveVO 新增设备动作参数
     * @return {@link DeviceAction} 结果
     */
    R<DeviceAction> saveDeviceAction(DeviceActionSaveVO deviceActionSaveVO);


    /**
     * Creates a new device command entry in the database.
     *
     * @param deviceCommandSaveVO The device command data to be saved.
     * @return The saved device command data.
     */
    R<DeviceCommand> saveDeviceCommand(DeviceCommandSaveVO deviceCommandSaveVO);


    /**
     * Queries device information using the MQTT protocol.
     *
     * @param topoQueryDeviceParam The device query parameters.
     * @return {@link R<TopoQueryDeviceResultVO>} The result of the device query.
     */
    R<TopoQueryDeviceResultVO> queryDeviceByMqtt(TopoQueryDeviceParam topoQueryDeviceParam);

    /**
     * 北向API-查询设备信息
     *
     * @param topoQueryDeviceParam 设备查询参数
     * @return {@link R<TopoQueryDeviceResultVO>} 设备查询结果
     */
    R<TopoQueryDeviceResultVO> queryDeviceByNorthbound(TopoQueryDeviceParam topoQueryDeviceParam);


    /**
     * Reports the heartbeat of a device.
     *
     * @param clientIdentifier The unique identifier of the device.
     * @param heartbeatTime    The timestamp of the heartbeat (always refreshes last_heartbeat_time).
     * @param eventHlc         Causal-clock HLC; when non-null and &gt;0, drives a monotonic CAS write to ONLINE; absent leaves connect status untouched.
     * @return {@link R<Boolean>} A response wrapper indicating the success of the heartbeat report.
     */
    R<Boolean> reportDeviceHeartbeat(String clientIdentifier, Long heartbeatTime, Long eventHlc);

    /**
     * 北向API-保存设备
     *
     * @param deviceSaveVO 设备保存参数
     * @return {@link R<DeviceResultVO>} 保存的设备信息
     */
    R<DeviceResultVO> saveDeviceByNorthbound(DeviceSaveVO deviceSaveVO);


    /**
     * 北向API-根据设备标识查询设备详情
     *
     * @param deviceIdentification 设备标识
     * @return {@link R<DeviceDetailsResultVO>} 设备详情信息
     */
    R<DeviceDetailsResultVO> getDeviceDetailByNorthbound(String deviceIdentification);

    /**
     * 下发设备命令（串行和并行）
     *
     * @param commandWrapper 命令包装参数
     * @return {@link R<List<DeviceCommandResultVO>>} 下发结果
     */
    R<List<DeviceCommandResultVO>> issueCommands(DeviceCommandWrapperParam commandWrapper);

    /**
     * 北向API-查询设备影子
     *
     * @param deviceIdentification 设备标识
     * @param startTime            开始时间戳（选填）
     * @param endTime              结束时间戳（选填）
     * @param serviceCode          服务编码（选填）
     * @param versionNo            产品版本序号（选填）。不传按设备当前绑定的版本解析物模型；
     *                             传入则按该历史版本快照解析 + 读对应 TD 子表
     * @return {@link R<ProductResultVO>} 设备影子信息
     */
    R<ProductResultVO> queryDeviceShadowByNorthbound(String deviceIdentification, Long startTime, Long endTime,
                                                     String serviceCode, String versionNo);

    /**
     * 北向API-查询设备时序数据。
     *
     * <p>与 {@link #queryDeviceShadowByNorthbound} 的分工：影子回答「现在（或某一刻）是多少」，
     * 本接口回答「这段时间怎么变的」。子表定位、版本路由与降采样窗口的选取全在 link 内部完成，
     * 调用方只给设备与时间窗。
     *
     * @param deviceIdentification 设备标识
     * @param serviceCode          服务编码（选填）。产品只有一个服务时可省，多个服务时不传会报错并列出可选值
     * @param propertyCodes        属性编码清单（选填）。为空时取该服务的前若干个属性，并置 propertiesTruncated
     * @param startTime            开始时间戳，19 位纳秒
     * @param endTime              结束时间戳，19 位纳秒
     * @param maxPoints            期望的最大数据点数（选填），服务端据此推降采样窗口
     * @return {@link R<DeviceTimeseriesResultVO>} 降采样后的时序数据
     */
    R<DeviceTimeseriesResultVO> queryDeviceTimeseriesByNorthbound(String deviceIdentification, String serviceCode,
                                                                  List<String> propertyCodes, Long startTime,
                                                                  Long endTime, Integer maxPoints, Boolean raw);

    /**
     * 北向API-修改设备状态
     *
     * @param deviceIdentification 设备标识
     * @param status               设备状态（0:未激活、1:已激活、2:已禁用）
     * @return {@link R<Boolean>} 修改结果
     */
    R<Boolean> updateDeviceStatusByNorthbound(String deviceIdentification, Integer status);

    /**
     * 北向API-设备清单。
     *
     * <p>唯一一个不给设备标识就能拉数据的入口，条数上限是硬约束。
     *
     * <p><b>刻意没有按设备名筛选的入参。</b>{@code device_name} 是加密列
     * （{@code Device} 上带 {@code EncryptTypeHandler}），库里存密文，而 typeHandler
     * 只对实体操作生效、对 wrapper 条件无效——传明文一行都匹配不到，改成 like 也没用，
     * 密文不保留子串。要支持按名字搜必须先有可搜索的镜像列，不能在这一层假装能筛。
     *
     * <p>{@code groupId} 走分组成员反查：先取该分组的设备标识清单，再按标识集合筛。
     * 成员数超过服务端上限时只取前一批并把结果标成截断——分组成员被截掉而不声明，
     * 会让「这组里没有异常设备」这种结论建立在不完整的集合上。
     *
     * @param productIdentification 产品标识，可空
     * @param groupId               设备分组ID，可空
     * @param connectStatus         连接状态，可空
     * @param limit                 返回条数上限，可空
     * @return {@link R<List<DeviceMcpResultVO>>} 设备清单
     */
    R<List<DeviceMcpResultVO>> listDevicesByNorthbound(String productIdentification, Long groupId,
                                                       Integer connectStatus, Integer limit);

    /**
     * 北向API-设备分组清单，扁平返回并带 parentId 与组内设备数。
     *
     * <p>设备名不可搜（加密列）之后，分组是选中一批设备的主要手段，所以这个入口与
     * {@code listDevicesByNorthbound} 的 {@code groupId} 是成对使用的。
     *
     * <p><b>不提供按分组名筛选</b>：{@code group_name} 同样是加密列，传明文匹配不到任何行。
     *
     * @param type  分组类型，可空
     * @param state 是否启用，可空
     * @param limit 返回条数上限，可空
     * @return {@link R<List<DeviceGroupMcpResultVO>>} 分组清单
     */
    R<List<DeviceGroupMcpResultVO>> listDeviceGroupsByNorthbound(Integer type, Boolean state, Integer limit);


    /**
     * 北向API-设备命令历史。<b>只读</b>，不提供下发。
     *
     * @param deviceIdentification 设备标识
     * @param status               命令状态，可空
     * @param limit                返回条数上限，可空
     * @return {@link R<List<DeviceCommandMcpResultVO>>} 命令历史
     */
    /**
     * 北向API-属性区间统计。
     *
     * @param deviceIdentification 设备标识
     * @param serviceCode          服务编码，可空
     * @param propertyCodes        属性编码清单，可空
     * @param startTime            开始时间戳，19 位纳秒
     * @param endTime              结束时间戳，19 位纳秒
     * @return {@link R<DeviceMetricStatsResultVO>} 区间统计
     */
    R<DeviceMetricStatsResultVO> queryMetricStatsByNorthbound(String deviceIdentification, String serviceCode,
                                                              List<String> propertyCodes, Long startTime,
                                                              Long endTime);

    /**
     * 北向API-多设备同属性横向对比。
     *
     * @param deviceIdentifications 参与对比的设备清单
     * @param serviceCode           服务编码，可空
     * @param propertyCode          被对比的属性编码
     * @param startTime             开始时间戳，19 位纳秒
     * @param endTime               结束时间戳，19 位纳秒
     * @return {@link R<DeviceComparisonResultVO>} 横向对比结果
     */
    R<DeviceComparisonResultVO> compareDevicesByNorthbound(List<String> deviceIdentifications, String serviceCode,
                                                           String propertyCode, Long startTime, Long endTime);

    R<List<DeviceCommandMcpResultVO>> listDeviceCommandsByNorthbound(String deviceIdentification,
                                                                      Integer status, Integer limit);

}
