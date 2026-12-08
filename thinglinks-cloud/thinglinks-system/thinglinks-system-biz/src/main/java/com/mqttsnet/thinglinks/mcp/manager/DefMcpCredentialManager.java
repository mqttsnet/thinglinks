package com.mqttsnet.thinglinks.mcp.manager;

import com.mqttsnet.basic.base.manager.SuperManager;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;

import java.util.List;

/**
 * <p>
 * 通用业务接口
 * MCP接入凭证
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
public interface DefMcpCredentialManager extends SuperManager<DefMcpCredential> {

    /**
     * 根据凭证哈希查询凭证
     *
     * @param credentialHash 凭证哈希
     * @return 凭证，不存在时返回 null
     */
    DefMcpCredential getByHash(String credentialHash);

    /**
     * 查询指定用户在指定租户下的凭证
     *
     * @param userId   用户ID
     * @param tenantId 租户ID
     * @return 凭证列表
     */
    List<DefMcpCredential> listByUserAndTenant(Long userId, Long tenantId);

    /**
     * 更新最后使用痕迹
     *
     * @param id 主键
     * @param ip 来源IP
     */
    void updateLastUsed(Long id, String ip);
}
