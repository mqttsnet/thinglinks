package com.mqttsnet.thinglinks.system.converter;

import cn.hutool.core.util.DesensitizedUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;

/**
 * Description:
 * 用户账号 MCP 出参转换器
 *
 * <p>白名单裁剪与脱敏集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 * {@code password} / {@code salt} / {@code idCard} / {@code wxOpenId} / {@code ddOpenId}
 * 绝不可出现在返回值中。
 *
 * <p>注意 {@code username} / {@code nickName} / {@code email} / {@code mobile} 在实体上标了
 * {@code EncryptTypeHandler} 且 {@code @TableName(autoResultMap = true)}，读出来即明文，此处必须脱敏。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/16
 */
public class DefUserMcpConverter {

    private DefUserMcpConverter() {
    }

    public static DefUserMcpResultVO toSelf(DefUser user) {
        if (user == null) {
            return null;
        }
        return DefUserMcpResultVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .nickName(user.getNickName())
                .email(DesensitizedUtil.email(user.getEmail()))
                .mobile(DesensitizedUtil.mobilePhone(user.getMobile()))
                .sex(user.getSex())
                .nation(user.getNation())
                .education(user.getEducation())
                .state(user.getState())
                .lastLoginTime(user.getLastLoginTime())
                .passwordErrorNum(user.getPasswordErrorNum())
                .passwordErrorLastTime(user.getPasswordErrorLastTime())
                .passwordExpireTime(user.getPasswordExpireTime())
                .build();
    }
}
