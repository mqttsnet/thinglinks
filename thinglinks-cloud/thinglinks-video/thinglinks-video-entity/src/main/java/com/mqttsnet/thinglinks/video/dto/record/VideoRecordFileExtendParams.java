package com.mqttsnet.thinglinks.video.dto.record;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * {@code video_record_file.extend_params} JSON 字符串字段的类型安全视图。
 * <p>
 * 与 {@code VideoChannelExtendParams} 同一套做法：实体上的 {@code extend_params} 是 String，
 * 业务代码通过 {@link #fromJson(String)} 与 {@link #toJsonString()} 在两端转换。
 * <p>
 * <b>这些字段为什么必须落库</b>：录像的权威副本在对象存储上，本地那份只是 ZLM 的中间产物。
 * 上传失败时元数据照样入库（{@code file_status=0}、{@code file_id} 为空），补传任务要能
 * 重新下载，就必须记住 ZLM 上的相对路径——Hook 报文过后再也拿不到它。退避时间与重试次数
 * 一并放这里，避免为一个低频补偿流程给主表加列。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
@Schema(description = "录像文件扩展参数（extend_params 字段）")
public class VideoRecordFileExtendParams implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * ZLM 回调里的录像文件相对路径（{@code on_record_mp4} 的 url），补传时据此重建下载地址。
     * <p>不存绝对路径：流媒体节点的 host/port 可能在两次尝试之间被改过，补传要按
     * {@code media_identification} 现查现拼。
     */
    @Schema(description = "ZLM 录像文件相对路径")
    private String zlmRecordUrl;

    /** 已尝试上传次数，含首次。只用于日志与排障，不作为筛选条件。 */
    @Schema(description = "已尝试上传次数")
    private Integer uploadRetryCount;

    /** 最近一次失败的异常类型；不记异常消息，避免把内网地址等细节写进库。 */
    @Schema(description = "最近一次上传失败的异常类型")
    private String uploadLastErrorType;

    /** 下次允许重试的时间戳（毫秒），由退避策略写入。 */
    @Schema(description = "下次允许重试的时间戳(毫秒)")
    private Long nextRetryTime;

    /**
     * 本地那份是否已经删掉。
     * <p>三态：{@code null} 没试过、{@code true} 已删、{@code false} 试过但失败。
     * 失败不影响录像可用（对象存储上那份才是权威），只是本地磁盘会多占一段时间。
     */
    @Schema(description = "ZLM 本地文件是否已删除")
    private Boolean localFileDeleted;

    // ---------------- 序列化工具 ----------------

    /**
     * 从 JSON 字符串反序列化；入参为 blank 时返回 null（由调用方决定是否用默认实例）。
     */
    public static VideoRecordFileExtendParams fromJson(String json) {
        if (StrUtil.isBlank(json)) {
            return null;
        }
        return JSON.parseObject(json, VideoRecordFileExtendParams.class);
    }

    /**
     * 序列化为 JSON 字符串。本类全字段 null 时返回 null，避免落库 {@code "{}"} 噪声。
     */
    public String toJsonString() {
        String json = JSON.toJSONString(this);
        return "{}".equals(json) ? null : json;
    }
}
