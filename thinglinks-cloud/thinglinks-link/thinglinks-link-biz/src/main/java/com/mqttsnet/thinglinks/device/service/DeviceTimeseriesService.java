package com.mqttsnet.thinglinks.device.service;

import com.mqttsnet.thinglinks.device.vo.query.DeviceTimeseriesQuery;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;

/**
 * 设备时序区间查询业务接口。
 *
 * <p>与 {@link DeviceShadowService} 的分工：影子回答「现在是多少」（带时间窗时是「那一刻是多少」），
 * 本接口回答「这段时间怎么变的」。两者读的是同一批 TD 子表，差别在聚合方式。
 *
 * <p><b>子表名的推导必须留在 link。</b>它由「设备绑定版本 → 超级表 → 子表」三跳组成，
 * 每一跳都依赖 link 内部的版本路由规则；复制到上游服务去拼，版本策略一改就会静默读错表。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public interface DeviceTimeseriesService {

    /**
     * 查询设备某个服务下若干属性在时间区间内的变化。
     *
     * @param query 设备、服务、属性、时间窗与点数上限
     * @return 降采样后的时序结果；设备、版本、服务、属性任一解析不出时抛业务异常
     */
    DeviceTimeseriesResultVO queryDeviceTimeseries(DeviceTimeseriesQuery query);

    /**
     * 属性区间统计（不分窗），整个区间聚合成一组数。
     *
     * <p>与 {@link #queryDeviceTimeseries} 的分工：这里回答「这段时间整体什么水平」，
     * 那里回答「怎么变的」。<b>不能拿降采样序列自己算</b>——avg 会变成「均值的均值」。
     *
     * @param query 设备、服务、属性与时间窗；maxPoints 在此不生效
     * @return 区间统计
     */
    DeviceMetricStatsResultVO queryMetricStats(DeviceTimeseriesQuery query);

    /**
     * 多设备同属性横向对比，在超级表上一次查完。
     *
     * <p>只有落在同一张超级表的设备才可比（产品 + 绑定版本 + 服务决定表名）。
     * 产品不同或版本不同的设备会被排除并带上原因，不静默丢弃。
     *
     * @param deviceIdentifications 参与对比的设备清单
     * @param serviceCode           服务编码，可空
     * @param propertyCode          被对比的属性编码
     * @param startTime             起始时间，19 位纳秒
     * @param endTime               结束时间，19 位纳秒
     * @return 横向对比结果
     */
    DeviceComparisonResultVO compareAcrossDevices(java.util.List<String> deviceIdentifications,
                                                  String serviceCode, String propertyCode,
                                                  Long startTime, Long endTime);
}
