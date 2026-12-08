package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;

import java.util.List;
import java.util.Set;

/**
 * 业务接口 - 统一通道表
 *
 * @author mqttsnet
 * @date 2026-03-31
 */
public interface VideoChannelService extends SuperService<Long, VideoChannel> {

    /**
     * 根据设备标识查询通道列表
     *
     * @param deviceIdentification 设备标识
     * @return 通道结果VO列表
     */
    List<VideoChannelResultVO> listByDeviceIdentification(String deviceIdentification);

    /**
     * 根据通道标识查询通道
     *
     * @param channelIdentification 通道标识
     * @return 通道结果VO
     */
    VideoChannelResultVO getByChannelIdentification(String channelIdentification);

    /**
     * 按通道所属设备批量回填接入协议。设备标识会先去重，再执行一次设备批量查询。
     * 历史设备协议为空时按 GB28181 返回；设备不存在时保持为空。
     *
     * @param channels 待回填的通道结果列表
     */
    void enrichAccessProtocols(List<VideoChannelResultVO> channels);

    /**
     * 按「设备+通道」批量同步通道（upsert）。
     * <p>国标走 Catalog 应答，ONVIF 等主动拉流协议在导入时构造通道，两者共用这一条写入路径。
     *
     * @param deviceIdentification 设备标识
     * @param channels             待同步的通道列表
     * @return 同步的通道数量
     */
    int syncChannels(String deviceIdentification, List<VideoChannel> channels);

    /**
     * 更新通道在线状态
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param online                在线状态
     */
    void updateOnlineStatus(String deviceIdentification, String channelIdentification, boolean online);

    /**
     * 将不在当前正数 Catalog 快照中的通道标记为离线。
     * 已离线行不会重复写库或重复发布状态事件；通道行及其关系始终保留。
     *
     * @param deviceIdentification 设备标识
     * @param aliveChannelIdentifications 当前快照中的在线/存活通道标识，不能为空
     * @return 实际变更为离线的通道数
     */
    int markStaleChannelsOffline(String deviceIdentification, Set<String> aliveChannelIdentifications);

    /**
     * 将设备的所有非离线通道标记为离线，用于合法的零通道 Catalog 快照。
     *
     * @param deviceIdentification 设备标识
     * @return 实际变更为离线的通道数
     */
    int markAllChannelsOffline(String deviceIdentification);

    /**
     * 将设备的所有离线通道标记为在线。
     *
     * <p>只给「通道状态没有独立来源」的协议用。国标的通道状态由 Catalog 上报，
     * 不能在这里臆测；而 JT/T 1078 的通道是平台按通道数生成的逻辑位，
     * 终端信令通着就代表这些通道可用，不跟随设备就会一直卡在离线上——
     * 设备离线联动置离线之后，再没有任何一条路径能把它们置回在线。
     *
     * @param deviceIdentification 设备标识
     * @return 实际变更为在线的通道数
     */
    int markAllChannelsOnline(String deviceIdentification);

    /**
     * 按通道标识逻辑删除
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    void removeByChannelIdentification(String deviceIdentification, String channelIdentification);

    /**
     * 统计设备下的通道数量
     *
     * @param deviceIdentification 设备标识
     * @return 通道数
     */
    int countByDeviceIdentification(String deviceIdentification);
}
