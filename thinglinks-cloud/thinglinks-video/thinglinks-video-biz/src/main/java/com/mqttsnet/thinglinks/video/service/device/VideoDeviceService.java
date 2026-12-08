package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceExtendParams;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;

import java.util.List;
import java.util.Set;

/**
 * 业务接口 - 统一设备表
 *
 * @author mqttsnet
 * @date 2026-03-31
 */
public interface VideoDeviceService extends SuperService<Long, VideoDevice> {

    /**
     * 根据设备标识查询设备
     *
     * @param deviceIdentification 设备标识
     * @return 设备结果VO
     */
    VideoDeviceResultVO getByDeviceIdentification(String deviceIdentification);

    /**
     * 保存设备信息
     *
     * @param saveVO 设备保存VO
     */
    void saveDeviceInfo(VideoDeviceSaveVO saveVO);

    /**
     * 更新设备信息
     *
     * @param updateVO 设备更新VO
     */
    void updateDeviceInfo(VideoDeviceUpdateVO updateVO);

    /**
     * 主动拉流设备（RTSP / ONVIF）的稳定标识，形如 {@code ONVIF_192.168.1.108_80}。
     * 暴露出来是为了让导入方能先判断设备在不在，而不是复刻一份格式——
     * 两处各写一份，改了一处就会变成「查不到所以新建」，然后撞唯一键。
     *
     * @param accessProtocol 接入协议
     * @param host           主机
     * @param port           端口
     * @return 设备标识
     */
    String buildActiveStreamDeviceIdentification(String accessProtocol, String host, Integer port);

    /**
     * 写入一次设备在线状态事件，这是 {@code online_status} 的唯一入口。
     *
     * <p>实体更新路径（{@code updateById}）已在映射层用 {@code FieldStrategy.NEVER}
     * 封死这一列，任何想改在线状态的地方都必须走这里。这样做是因为在线状态的正确性
     * 取决于<em>事件发生的先后</em>，而不是<em>写库的先后</em>：心跳跑在 video-server、
     * 超时探活跑在 iot-executor，两个进程各自持有几百毫秒前的快照。若按写库顺序决胜负，
     * 定时任务总是后写、总是赢，设备会被稳定判成离线。
     *
     * <p>因此写入是一次基于因果时钟的 CAS：仅当库内 {@code last_status_event_hlc}
     * 严格小于本次 {@code eventHlc} 时才覆盖。时钟由 {@code VideoStatusEventClock#next()}
     * 生成，调用方不要自造。列为 {@code NOT NULL DEFAULT 0}，存量行的 0 小于任何合法
     * 时钟，因此首个事件总能写入。
     *
     * <p>返回 {@code false} 不是故障，而是"库里已有更新的状态事件"——本次是迟到的旧事件，
     * 按 event-time 语义丢弃。<strong>调用方据此决定要不要跟进副作用</strong>：
     * 缓存刷新、离线事件、通道联动都只应在返回 {@code true} 时进行，否则会出现
     * "库里在线、缓存和前端却显示离线"。
     *
     * <p>CAS 成功后本方法自行完成两件事，调用方不必重复：把设备缓存刷成同一状态；
     * 置离线时把该设备名下的通道一并置离线（反向不成立——上线后通道状态由 Catalog 同步决定）。
     *
     * @param deviceIdentification 设备国标编号，不能为空
     * @param lastKeepaliveTime    本次心跳时间；为空则不动该列（注册、注销、强制下线都传 null）
     * @param onlineStatus         目标在线状态，不能为空
     * @param eventHlc             事件因果时钟，必须为正数
     * @return CAS 是否生效；{@code false} 表示库内已有更新的事件，本次被丢弃
     * @see com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock
     */
    boolean updateDeviceLiveness(String deviceIdentification, String lastKeepaliveTime,
                              Boolean onlineStatus, Long eventHlc);

    /**
     * 按需合并设备 {@code protocol_config} 字段（patch 语义）。
     * <p>
     * patch 中非 null 的字段会覆盖 DB 现有值，为 null 的字段保持原样不动。适合多个
     * 不同 handler（REGISTER / Catalog / DeviceInfo）各自写自己关心的字段、互不干扰。
     *
     * @param deviceIdentification 设备国标编号
     * @param patch                只包含要更新字段的 VideoDeviceProtocolConfig 实例
     */
    void patchProtocolConfig(String deviceIdentification, VideoDeviceProtocolConfig patch);

    /**
     * 按需合并设备 {@code extend_params} 字段（patch 语义）。
     * <p>
     * 内部会先 {@link VideoDeviceExtendParams#fromJson} 反序列化现值，调用
     * {@link VideoDeviceExtendParams#merge} 合并 patch，再 toJsonString 回写。
     *
     * @param deviceIdentification 设备国标编号
     * @param patch                只包含要更新字段的 VideoDeviceExtendParams 实例
     */
    void patchExtendParams(String deviceIdentification, VideoDeviceExtendParams patch);

    /**
     * 强制设备下线（更新状态 + 清理缓存）
     *
     * @param deviceIdentification 设备国标编号
     */
    /**
     * Catalog 同步收尾：写通道数与同步时间，并按存活集合把陈旧通道置为离线。
     *
     * @param deviceIdentification        设备国标编号
     * @param aliveChannelIdentifications 本轮同步到的存活通道编号
     * @param expectedCount               设备声明的通道总数
     * @param syncTime                    本轮同步时间
     */
    void finalizeCatalogSync(String deviceIdentification,
                             Set<String> aliveChannelIdentifications,
                             int expectedCount,
                             String syncTime);

    /**
     * 强制设备下线（更新状态 + 清理缓存）
     *
     * @param deviceIdentification 设备国标编号
     */
    void forceOffline(String deviceIdentification);

    /**
     * 统计在线设备数
     */
    long countOnline();

    /**
     * 统计离线设备数
     */
    long countOffline();


    /**
     * 统计设备总数
     */
    long countTotal();

    /**
     * 查询所有在线设备
     *
     * @return 在线设备列表
     */
    List<VideoDeviceResultVO> listOnlineDevices();

    /**
     * 按接入协议列出设备。
     *
     * @param accessProtocol 接入协议，取值见 AccessProtocolEnum
     * @return 该协议下的设备列表
     */
    List<VideoDeviceResultVO> listByAccessProtocol(String accessProtocol);

    /**
     * 删除设备及其所有通道（级联删除，纯业务层）。
     * 活跃通道检查由 Controller 层完成（需要协议层的 SsrcTransactionManager）。
     *
     * @param deviceIdentification 设备标识
     */
    void deleteDeviceWithChannels(String deviceIdentification);

    /**
     * 重建当前租户的「终端手机号 → 租户」索引。
     *
     * <p>索引平时由建档与删除维护，这个方法负责补两种缺口：一是早于索引机制建档的存量设备，
     * 二是直接改库、导入数据这类绕过服务层的写入。重建只会动本租户名下的条目。
     *
     * @return 本租户登记在索引里的终端数
     */
    int refreshJt1078TenantIndex();
}
