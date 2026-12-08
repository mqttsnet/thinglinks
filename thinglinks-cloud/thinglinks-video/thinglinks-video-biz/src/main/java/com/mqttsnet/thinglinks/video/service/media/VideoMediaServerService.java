package com.mqttsnet.thinglinks.video.service.media;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerResultVO;
import com.mqttsnet.thinglinks.video.vo.save.media.VideoMediaServerSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.media.VideoMediaServerUpdateVO;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;


/**
 * <p>
 * 业务接口
 * 流媒体服务器信息表
 * </p>
 *
 * @author mqttsnet
 * @date 2024-07-03 17:56:38
 * @create [2024-07-03 17:56:38] [mqttsnet]
 */
public interface VideoMediaServerService extends SuperService<Long, VideoMediaServer> {


    /**
     * 保存流媒体服务器信息
     *
     * @param saveVO 保存参数
     * @return {@link VideoMediaServerSaveVO} 实体
     */
    VideoMediaServerSaveVO saveMediaServer(VideoMediaServerSaveVO saveVO);

    /**
     * 更新流媒体服务器信息
     *
     * @param updateVO 更新参数
     * @return {@link VideoMediaServerUpdateVO} 实体
     */
    VideoMediaServerUpdateVO updateMediaServer(VideoMediaServerUpdateVO updateVO);


    /**
     * 删除流媒体服务器信息
     *
     * @param id 流媒体服务器ID
     * @return {@link Boolean} 删除结果
     */
    Boolean deleteMediaServer(Long id);

    /**
     * 获取流媒体服务器详情
     *
     * @param id id
     * @return {@link VideoMediaServerResultVO} 结果实体
     */
    VideoMediaServerResultVO getMediaServerDetails(Long id);


    /**
     * 根据媒体唯一标识获取流媒体服务器详情
     *
     * @param mediaIdentification 流媒体唯一标识
     * @return {@link VideoMediaServerResultVO} 结果实体
     */
    VideoMediaServerResultVO getOneByMediaIdentification(String mediaIdentification);

    /**
     * 根据媒体唯一标识获取流媒体服务器详情
     *
     * @param mediaIdentification 流媒体唯一标识
     * @return {@link VideoMediaServerResultDTO} 结果实体
     */
    VideoMediaServerResultDTO getVideoMediaServerResultDTO(String mediaIdentification);


    /**
     * 查询流媒体信息VO列表
     *
     * @param query 查询参数
     * @return {@link List<VideoMediaServerResultDTO>} 流媒体信息VO列表
     */
    List<VideoMediaServerResultDTO> getVideoMediaServerResultDTOList(VideoMediaServerPageQuery query);

    /**
     * 设为默认节点（自动取消同租户下的旧默认）。
     *
     * <p>与 {@code VideoSipConfigService#setDefault} 同一套语义：每租户仅一条为默认。
     *
     * @param id 节点主键
     */
    void setDefault(Long id);

    /**
     * 挑一个默认节点用于绑定：默认节点里心跳最近的一台。
     *
     * <p>给设备注册用——注册时就把设备绑到具体节点上，而不是一律写占位值 auto。
     * 没有配置默认节点、或默认节点全都不可用时返回空，调用方自行回退。
     *
     * @return 可用的默认节点；没有则 {@link Optional#empty()}
     */
    Optional<VideoMediaServerResultDTO> pickDefaultForBinding();

    /**
     * 建档时给设备绑一个节点标识：默认节点里心跳最近的那台。
     *
     * <p>{@link #pickDefaultForBinding()} 的兜底版，给建档路径直接用：选不到就返回占位值
     * {@code auto}（还没配默认节点、默认节点全不可用、或查询本身失败），点播时再现选。
     * <b>绝不抛异常</b>——设备能不能建档，和平台有没有流媒体节点是两回事，
     * 注册链路尤其不能被这一步拖垮。
     *
     * @return 节点标识，或占位值 {@code auto}
     */
    String resolveBindingMediaIdentification();

    /**
     * 取流用的选节点：设备上记的标识优先，占位值 auto 则现选。
     *
     * <p>实时点播、回放、下载、JT1078 取流共用这一份，避免各写一份后逐渐分叉——
     * 之前回放和下载就漏了 auto 占位判断，新注册设备一律不可用。
     *
     * @param mediaIdentification 设备上记录的节点标识，可能是 auto 或空
     * @return 可用节点
     * @throws com.mqttsnet.basic.exception.BizException 指定的节点不存在，或一个可用节点都没有
     */
    VideoMediaServerResultDTO resolveForStreaming(String mediaIdentification);

    /**
     * 流媒体服务上线
     *
     * <p>上线有多个并发写入方：ZLM 的 keepalive hook（每 hook_alive_interval 一次）
     * 与心跳任务。返回值来自条件更新真正影响的行数，而不是调用方手里的快照，
     * 因此可以直接当作「本次调用把它从离线翻成了在线」的唯一判据——
     * 并发调用中只会有一个拿到 {@code true}，据此发上线事件不会重复。
     *
     * @param mediaServer 流媒体服务器信息
     * @return true 表示本次调用发生了状态翻转；false 表示此前已是在线（重复调用）
     */
    boolean serverOnline(VideoMediaServerResultDTO mediaServer);


    /**
     * 流媒体服务下线
     *
     * <p>与 {@link #serverOnline} 同一套判据：返回值取自条件更新真正影响的行数。
     * 下线同样有多路并发（单类型心跳与 refreshAll 是两个调度入口），
     * 照调用方的快照判会让同一次下线发出多个离线事件。
     *
     * @param mediaServer 流媒体服务器信息
     * @return true 表示本次调用发生了状态翻转；false 表示此前已是离线（重复调用）
     */
    boolean serverOffline(VideoMediaServerResultDTO mediaServer);

    /**
     * 只刷新最后存活时间，不动在线状态。
     *
     * <p>给「hook 到了、但平台反向探测不通」这条路用：这时 {@link #updateServerMetrics} 拿不到指标、
     * 顺带也刷不了存活时间，节点就会显示成「在线，但最后存活时间停在很久以前」。
     * hook 报文本身就是存活证据，存活时间该跟着它走。
     *
     * @param mediaIdentification 媒体唯一标识
     */
    void touchAliveTime(String mediaIdentification);

    /**
     * 更新流媒体服务器性能指标（心跳上报时调用）
     *
     * @param mediaIdentification 媒体唯一标识
     * @param cpuUsage            CPU使用率
     * @param memoryUsage         内存使用率
     * @param currentStreams       当前流数量
     * @param networkInSpeed      入网速率bytes/s
     * @param networkOutSpeed     出网速率bytes/s
     */
    void updateServerMetrics(String mediaIdentification,
                             BigDecimal cpuUsage,
                             BigDecimal memoryUsage,
                             Integer currentStreams,
                             Long networkInSpeed,
                             Long networkOutSpeed);

    /**
     * 实时查询流媒体服务器性能指标（直接调用 ZLM HTTP API）
     *
     * @param id 流媒体服务器 ID
     * @return {@link VideoMediaServerMetricsResultVO} 实时性能指标
     */
    VideoMediaServerMetricsResultVO getRealTimeMetrics(Long id);

    /**
     * 测试流媒体服务器连接
     *
     * @param host     服务器地址
     * @param httpPort HTTP端口
     * @param secret   鉴权密钥
     * @return 连接是否成功
     */
    boolean testConnection(String host, Integer httpPort, String secret);
}
