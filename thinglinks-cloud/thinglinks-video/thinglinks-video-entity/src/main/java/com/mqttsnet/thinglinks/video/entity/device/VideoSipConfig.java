package com.mqttsnet.thinglinks.video.entity.device;

import static com.baomidou.mybatisplus.annotation.SqlCondition.EQUAL;
import static com.mqttsnet.thinglinks.model.constant.Condition.LIKE;

import java.io.Serial;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.mqttsnet.basic.base.entity.Entity;
import com.mqttsnet.basic.mybatis.typehandler.EncryptTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

/**
 * Description:
 * 租户 SIP 服务配置实体。
 * <p>
 * 每个租户可以有多条 SIP 配置（多域接入），通过 {@code isDefault} 标记默认配置。
 * {@code sipId} 全局唯一（跨租户不重复），通过 Redis Hash 校验。
 * {@code sipPassword} 使用 AES 加密存储。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-10
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
@Builder(toBuilder = true)
@TableName(value = "video_sip_config", autoResultMap = true)
public class VideoSipConfig extends Entity<Long> {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 配置名称(如: 北京公安域)
     */
    @TableField(value = "config_name", condition = LIKE)
    private String configName;

    /**
     * SIP 服务器编号（设备端 GB28181 配置中的「SIP 服务器编号」对应值，20 位数字）。
     * <p>全局唯一（跨租户不重复），通过 Redis Hash 校验。
     * <p>注意：这是<b>本平台对外暴露的 SIP 服务器编号</b>，所有接入本配置的 GB28181 设备必须把此值填入设备端
     * 「SIP 服务器编号」字段；不要错填成设备自己的国标编号，否则出站 INVITE 的 From 用户名会与设备自身重叠，
     * 设备会在 200 OK 之后立即回 BYE 拆 dialog。
     */
    @TableField(value = "sip_id", condition = EQUAL)
    private String sipId;

    /**
     * SIP 域
     */
    @TableField(value = "sip_domain", condition = EQUAL)
    private String sipDomain;

    /**
     * SIP 认证密码(AES 加密存储)
     */
    @TableField(value = "sip_password", typeHandler = EncryptTypeHandler.class)
    private String sipPassword;


    /**
     * 是否默认(1=是, 出站消息用, 每租户仅一条)
     */
    @TableField(value = "is_default", condition = EQUAL)
    private Integer isDefault;

    /**
     * 注册有效期(秒, 空=用全局默认)
     */
    @TableField(value = "register_interval")
    private Integer registerInterval;

    /**
     * 状态(0=禁用/1=启用)
     */
    @TableField(value = "status", condition = EQUAL)
    private Integer status;

    /**
     * 注册来源IP白名单：支持单个IP与CIDR网段，逗号/换行分隔；留空表示不启用
     */
    @TableField(value = "ip_whitelist")
    private String ipWhitelist;
    /**
     * 是否允许设备自动建档（0=否/1=是）
     * <p>关掉之后，注册进来的编号必须已经在设备台账里，否则一律拒绝。
     * 已交付、台账固定的现场关掉它，能挡住"拿共享口令注册成一台设备"这条路。
     */
    @TableField(value = "allow_device_auto_register", condition = EQUAL)
    private Integer allowDeviceAutoRegister;
    /**
     * 自动建档设备的通道数上限
     * <p>一台真摄像机不会报几百个通道，一个伪装成设备的下级平台一定会。超过这个数就挂起目录同步，
     * 让管理员确认要不要把它登记成下级平台。大路数 NVR 合法存在，所以做成可配而不是写死。
     */
    @TableField(value = "auto_register_channel_limit", condition = EQUAL)
    private Integer autoRegisterChannelLimit;

    /**
     * 备注
     */
    @TableField(value = "remark")
    private String remark;

    /**
     * 创建人组织
     */
    @TableField(value = "created_org_id", condition = EQUAL)
    private Long createdOrgId;

    /**
     * 逻辑删除标识
     */
    @TableLogic
    @TableField(value = "deleted", condition = EQUAL)
    private Integer deleted;
}
