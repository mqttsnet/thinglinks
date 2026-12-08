package com.mqttsnet.thinglinks.mcp.manager.impl;

import com.mqttsnet.basic.base.manager.impl.SuperManagerImpl;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.manager.DefMcpCredentialManager;
import com.mqttsnet.thinglinks.mcp.mapper.DefMcpCredentialMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 通用业务实现类
 * MCP接入凭证
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class DefMcpCredentialManagerImpl extends SuperManagerImpl<DefMcpCredentialMapper, DefMcpCredential>
        implements DefMcpCredentialManager {

    @Override
    public DefMcpCredential getByHash(String credentialHash) {
        return getOne(Wraps.<DefMcpCredential>lbQ().eq(DefMcpCredential::getCredentialHash, credentialHash));
    }

    @Override
    public List<DefMcpCredential> listByUserAndTenant(Long userId, Long tenantId) {
        return list(Wraps.<DefMcpCredential>lbQ()
                .eq(DefMcpCredential::getUserId, userId)
                .eq(DefMcpCredential::getTenantId, tenantId)
                .orderByDesc(DefMcpCredential::getCreatedTime));
    }

    @Override
    public void updateLastUsed(Long id, String ip) {
        update(Wraps.<DefMcpCredential>lbU()
                .set(DefMcpCredential::getLastUsedTime, LocalDateTime.now())
                .set(DefMcpCredential::getLastUsedIp, ip)
                .eq(DefMcpCredential::getId, id));
    }
}
