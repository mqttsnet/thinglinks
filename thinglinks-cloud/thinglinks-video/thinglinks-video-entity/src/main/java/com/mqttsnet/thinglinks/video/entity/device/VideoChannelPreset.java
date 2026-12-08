package com.mqttsnet.thinglinks.video.entity.device;

import static com.baomidou.mybatisplus.annotation.SqlCondition.EQUAL;

import java.io.Serial;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mqttsnet.basic.base.entity.Entity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

/**
 * Description:
 * 通道预置位实体。
 * 对应数据库表 {@code video_channel_preset}，是平台侧的预置位登记簿。
 * <p>
 * 为什么需要这张表：预置位的名字在多数协议里根本传不回来——国标的 PTZCmd 只有编号，
 * 没有名字字段；能读到名字的 ONVIF 也要一次 SOAP 往返。没有登记簿，页面就只能让人
 * 盲填 1-255 的数字，既看不到设备上有哪些位，也说不出每个位对着哪儿。
 * <p>
 * 字段说明：
 * <ul>
 *   <li>{@code presetToken} — 协议原生标识，是这张表的业务身份。国标下就是编号的十进制字符串，
 *       ONVIF 下是设备自己给的 token（不保证是数字）</li>
 *   <li>{@code presetId} — 国标风格的整数编号；token 不是纯数字时为空</li>
 *   <li>{@code presetSource} — 来源（1=从设备同步，2=平台设置）。区分"设备上真有这个位"
 *       和"平台以为有"</li>
 *   <li>{@code syncTime} — 最近一次从设备同步到的时间，仅同步来源有值</li>
 * </ul>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
@Builder(toBuilder = true)
@TableName(value = "video_channel_preset", autoResultMap = true)
public class VideoChannelPreset extends Entity<Long> {
    @Serial
    private static final long serialVersionUID = 1L;

    @TableField(value = "device_identification", condition = EQUAL)
    private String deviceIdentification;

    @TableField(value = "channel_identification", condition = EQUAL)
    private String channelIdentification;

    @TableField(value = "preset_token", condition = EQUAL)
    private String presetToken;

    @TableField(value = "preset_id", condition = EQUAL)
    private Integer presetId;

    @TableField(value = "preset_name", condition = EQUAL)
    private String presetName;

    @TableField(value = "preset_source", condition = EQUAL)
    private Integer presetSource;

    @TableField(value = "sync_time", condition = EQUAL)
    private LocalDateTime syncTime;

    @TableField(value = "remark", condition = EQUAL)
    private String remark;

    @TableField(value = "created_org_id", condition = EQUAL)
    private Long createdOrgId;

    /**
     * 逻辑删除标识:0-未删除 1-已删除
     */
    @TableLogic
    @TableField(value = "deleted", condition = EQUAL)
    private Integer deleted;
}
