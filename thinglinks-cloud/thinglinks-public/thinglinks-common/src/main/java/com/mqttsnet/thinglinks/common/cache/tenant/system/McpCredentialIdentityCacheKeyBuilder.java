package com.mqttsnet.thinglinks.common.cache.tenant.system;

import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * MCP 凭证还原出的身份快照缓存 key
 * [服务模块名:]业务类型[:业务字段][:value类型][:业务值]
 * system:def_mcp_credential:credential_hash:obj:{sha256} -> DefMcpCredentialIdentityResultVO
 * <p>
 * #def_mcp_credential
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
public class McpCredentialIdentityCacheKeyBuilder implements CacheKeyBuilder {

    /**
     * 缓存的是一次<b>授权判定</b>，不是普通业务数据，过期时间必须短。
     *
     * <p>凭证被禁用、删除、改名这类走管理端的变更会主动清理本 key，立即生效；
     * 这个 TTL 兜的是<b>清不到的那些</b>——持有人被停用、企业到期、人员调动导致组织变化。
     * 这些在 {@code resolveIdentity} 里是现查的，缓存后最长晚这么久才生效。
     *
     * <p>调长了省不下多少（命中率本来就接近 1），却直接放大失效窗口，不要为了跑分往上调。
     */
    private static final Duration EXPIRE = Duration.ofSeconds(60);

    /**
     * @param credentialHash 凭证的 SHA-256，<b>不是明文</b>
     */
    public static CacheKey builder(String credentialHash) {
        return new McpCredentialIdentityCacheKeyBuilder().key(credentialHash);
    }

    /**
     * 凭证校验发生在身份还原<b>之前</b>，此刻上下文里还没有租户，
     * 这个 key 本身也是全局的（一个凭证只属于一个租户），所以不带租户段。
     */
    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.SYSTEM;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.System.MCP_CREDENTIAL;
    }

    /**
     * 业务字段用凭证摘要，<b>不能用明文</b>：key 会出现在 {@code KEYS}、慢日志与监控里，
     * 明文进了 key 等于把凭证抄了一份到这些地方。摘要与库里存的是同一个值，不额外扩大暴露面。
     */
    @Override
    public String getField() {
        return "credential_hash";
    }

    @Override
    public ValueType getValueType() {
        return ValueType.obj;
    }

    @Override
    public Duration getExpire() {
        return EXPIRE;
    }
}
