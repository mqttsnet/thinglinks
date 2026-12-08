package com.mqttsnet.thinglinks.mcp.entity;

import com.baomidou.mybatisplus.annotation.TableField;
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

import java.io.Serial;
import java.time.LocalDateTime;

import static com.baomidou.mybatisplus.annotation.SqlCondition.EQUAL;
import static com.mqttsnet.thinglinks.model.constant.Condition.LIKE;

/**
 * <p>
 * 实体类
 * MCP接入凭证
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
@Builder
@TableName(value = "def_mcp_credential", autoResultMap = true)
public class DefMcpCredential extends Entity<Long> {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户ID
     */
    @TableField(value = "user_id", condition = EQUAL)
    private Long userId;
    /**
     * 租户ID
     */
    @TableField(value = "tenant_id", condition = EQUAL)
    private Long tenantId;
    /**
     * 凭证名称
     */
    @TableField(value = "name", condition = LIKE)
    private String name;
    /**
     * 凭证哈希，仅用于校验时精确命中
     */
    @TableField(value = "credential_hash", condition = EQUAL)
    private String credentialHash;
    /**
     * 凭证密文，落库前由 EncryptTypeHandler 加密，读取时自动解密为明文
     */
    @TableField(value = "credential_cipher", typeHandler = EncryptTypeHandler.class)
    private String credentialCipher;
    /**
     * 状态
     */
    @TableField(value = "status")
    private Boolean status;
    /**
     * 过期时间
     */
    @TableField(value = "expire_time")
    private LocalDateTime expireTime;
    /**
     * 最后使用时间
     */
    @TableField(value = "last_used_time")
    private LocalDateTime lastUsedTime;
    /**
     * 最后使用IP
     */
    @TableField(value = "last_used_ip", condition = EQUAL)
    private String lastUsedIp;
    /**
     * 作用域码，逗号分隔；{@code *} 表示全部（含将来新增的能力域）。
     *
     * <p>限的是「能调哪些工具」，不是「能看到哪些数据」——只勾了设备域的凭证，
     * 依然看得到本企业全部设备。
     */
    @TableField(value = "scope")
    private String scope;
    /**
     * 备注
     */
    @TableField(value = "remark", condition = LIKE)
    private String remark;

}
