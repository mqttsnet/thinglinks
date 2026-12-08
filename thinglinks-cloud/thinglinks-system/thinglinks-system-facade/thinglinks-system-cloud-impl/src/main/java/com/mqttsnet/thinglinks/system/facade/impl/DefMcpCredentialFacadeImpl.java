package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CacheOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.tenant.system.McpCredentialIdentityCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.McpCredentialHasher;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.system.api.DefMcpCredentialApi;
import com.mqttsnet.thinglinks.system.facade.DefMcpCredentialFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * 远程实现：向 system 服务校验 MCP 凭证，命中 Redis 时不出网。
 *
 * <p><b>为什么必须缓存</b>：MCP 是无状态协议，客户端每次 {@code tools/call} 都重新带凭证，
 * 没有会话可依附。不缓存的话每一次工具调用都要付「网关→system 一跳 + 查凭证 + 写最后使用时间 +
 * 再查一次身份」的钱。这套固定开销在秒级，而一次对话动辄十几次工具调用——
 * 这是<b>用户能直接感受到的延迟</b>，不是后台的账。
 *
 * <p>缓存与回源的分工照 {@code DefResourceFacadeImpl}：这里只管命中与回源，
 * 权威数据始终在 system 侧的库里，Redis 只是它前面的一层。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DefMcpCredentialFacadeImpl implements DefMcpCredentialFacade {

    private final CacheOps cacheOps;

    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private DefMcpCredentialApi defMcpCredentialApi;

    @Override
    public R<DefMcpCredentialIdentityResultVO> verify(DefMcpCredentialVerifyParamVO param) {
        String credentialHash = McpCredentialHasher.hash(param == null ? null : param.getCredential());
        if (StrUtil.isBlank(credentialHash)) {
            return R.success(null);
        }

        try {
            CacheKey cacheKey = McpCredentialIdentityCacheKeyBuilder.builder(credentialHash);
            // cacheNullValues=true：无效凭证同样缓存。不缓存的话，一个配错凭证的客户端会按重试节奏
            // 反复打到库上，而这正是最该扛住的情况——凭证错的客户端往往重试得比正常的还勤
            CacheResult<DefMcpCredentialIdentityResultVO> cached =
                    cacheOps.get(cacheKey, key -> loadIdentity(param), true);
            DefMcpCredentialIdentityResultVO identity = cached.getValue();
            if (identity != null && (!UserSessionVersion.current(identity.getUserId()).equals(identity.getAccountVersion())
                    || identity.getEmployeeId() == null
                    || !UserSessionVersion.employeeIsCurrent(identity.getEmployeeId(), identity.getEmployeeVersion()))) {
                // 禁用账号时仍在执行的查询可能回写旧值，命中时也要检查版本。
                cacheOps.del(cacheKey);
                return R.success(loadIdentity(param));
            }
            return R.success(identity);
        } catch (Exception e) {
            if (causedByRemoteCall(e)) {
                // 回源本身失败：上抛给过滤器按「校验链路不可用」处理（503），不能当成凭证无效（401）。
                // 缓存实现可能把 loader 的异常包一层，所以按因果链判断而不是按类型 catch
                throw e;
            }
            // Redis 不可用不该让整条 MCP 链路瘫掉——凭证还能校验，只是每次都要出网。
            // 降级直连的代价是慢，比直接 503 强
            log.warn("[mcp-credential] 缓存不可用，本次直连 system 校验", e);
            return R.success(loadIdentity(param));
        }
    }

    private static boolean causedByRemoteCall(Throwable e) {
        for (Throwable current = e; current != null; current = current.getCause()) {
            if (current instanceof RemoteCallException) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    /**
     * 回源：向 system 查库。
     *
     * <p>远程调用失败与「凭证无效」必须区分开：前者抛 {@link RemoteCallException} 让上层报 503，
     * 后者返回 {@code null} 让上层报 401。混成一种的后果是 system 抖一下，
     * 用户就收到一串鉴权失败，然后去重置一把其实完全有效的凭证。
     *
     * <p>返回 {@code null} 会被 {@code cacheNullValues} 当作空值缓存住；异常则不会写缓存。
     */
    private DefMcpCredentialIdentityResultVO loadIdentity(DefMcpCredentialVerifyParamVO param) {
        R<DefMcpCredentialIdentityResultVO> result = defMcpCredentialApi.verify(param);
        if (result == null || result.getCode() == R.TIMEOUT_CODE || !Boolean.TRUE.equals(result.getIsSuccess())) {
            throw new RemoteCallException(result == null ? null : result.getMsg());
        }
        return result.getData();
    }

    /**
     * 回源失败的信号。用异常而不是返回值，是因为 {@code cacheOps.get} 的 loader
     * 只能通过抛异常来表达「这次别写缓存」——返回 null 会被当成「查到了，是空的」缓存起来。
     */
    static class RemoteCallException extends RuntimeException {

        RemoteCallException(String message) {
            super(message);
        }
    }
}
