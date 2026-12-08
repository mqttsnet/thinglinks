package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceShadowMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;

import java.util.List;

/**
 * 设备-MCP 接口。
 *
 * <p>与 {@link DeviceOpenInnerFacade} 的分工：那组带 {@code ByNorthbound} 后缀的是<b>北向</b>语义、
 * openapi 对外开放；本组只服务 AI 服务的 MCP 工具。分开是为了让 MCP 这边的裁剪与数据权限收窄
 * 不波及对外接口。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public interface DeviceMcpFacade {

    /**
     * 设备详情。
     *
     * @param deviceIdentification 设备标识
     * @return 设备详情；不存在或不在数据范围内时 data 为 null
     */
    R<DeviceDetailsResultVO> getDevice(String deviceIdentification);

    /**
     * 设备清单。唯一一个不给设备标识就能拉数据的入口，条数上限是硬约束。
     *
     * @param productIdentification 产品标识，可空
     * @param groupId               设备分组ID，可空
     * @param connectStatus         连接状态，可空
     * @param limit                 返回条数上限，可空
     * @return 设备清单，每行带符合条件的总数
     */
    R<List<DeviceMcpResultVO>> listDevices(String productIdentification, Long groupId,
                                            Integer connectStatus, Integer limit);

    /**
     * 设备命令历史。只读，不提供下发。
     *
     * @param deviceIdentification 设备标识
     * @param status               命令状态，可空
     * @param limit                返回条数上限，可空
     * @return 命令历史，按下发时间倒序
     */
    R<List<DeviceCommandMcpResultVO>> listDeviceCommands(String deviceIdentification, Integer status, Integer limit);

    /**
     * 设备影子快照：带数据权限的设备解析 + 影子取数，一次返回。
     *
     * @param deviceIdentification 设备标识
     * @param serviceCode          服务编码，可空
     * @param startTime            起始时间，19 位纳秒，可空
     * @param endTime              结束时间，19 位纳秒，可空
     * @return 影子快照；设备不存在或不在数据范围内时 data 为 null
     */
    R<DeviceShadowMcpResultVO> getDeviceShadowSnapshot(String deviceIdentification, String serviceCode,
                                                        Long startTime, Long endTime);

    /**
     * 设备时序数据。默认按跨度降采样，{@code raw=true} 时返回原始上报行。
     */
    R<DeviceTimeseriesResultVO> queryTimeseries(String deviceIdentification, String serviceCode,
                                                 List<String> propertyCodes, Long startTime, Long endTime,
                                                 Integer maxPoints, Boolean raw);

    /**
     * 属性区间统计（不分窗）。avg 不能从降采样结果反推，故单独一条查询。
     */
    R<DeviceMetricStatsResultVO> queryMetricStats(String deviceIdentification, String serviceCode,
                                                   List<String> propertyCodes, Long startTime, Long endTime);

    /**
     * 多设备同属性横向对比。只有同产品同绑定版本的设备才可比。
     */
    R<DeviceComparisonResultVO> compareDevices(List<String> deviceIdentifications, String serviceCode,
                                                String propertyCode, Long startTime, Long endTime);

    /**
     * 设备位置。按设备标识或行政区划筛，两者至少给一个。
     *
     * <p>返回空清单表示<b>这些设备没有录入位置</b>，不代表设备不存在或已离线——
     * 位置与设备档案分表，没录位置是常态。
     *
     * @param deviceIdentifications 设备标识，逗号分隔，可空
     * @param provinceCode          省级行政区编码，可空
     * @param cityCode              地市级行政区编码，可空
     * @param regionCode            区县级行政区编码，可空
     * @param limit                 返回条数上限，可空
     * @return 位置清单
     */
    R<List<DeviceLocationMcpResultVO>> listDeviceLocations(String deviceIdentifications, String provinceCode,
                                                          String cityCode, String regionCode, Integer limit);

}
