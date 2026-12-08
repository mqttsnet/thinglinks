package com.mqttsnet.thinglinks.video.jt1078;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.Jt1078TenantIndexCacheVO;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Description:
 * JT/T 1078 入站租户路由。
 *
 * <p>车载终端的上行报文里只有一个手机号，没有任何租户信息，而设备档案、在线状态这些都在租户库里。
 * 平台必须先把手机号翻成租户 ID 并绑到上下文上，后面的查询才知道该切哪个库——
 * 少了这一步，动态数据源会去找一个名字里租户段为空的库，第一条注册消息就失败。
 *
 * <p>做法与国标同构：国标在 {@code SIPRequestProcessorParent#handlerTenantId} 里按 sipId 查
 * Redis 全局 Hash，这里按手机号查 {@code def_jt1078_tenant_index}，只是查询键不同。
 *
 * <p><b>用完必须 {@link #clear()}</b>。Netty 的 IO 线程是复用的，一条连接处理完不清理，
 * 下一条连接（很可能是另一个租户的终端）会顺着残留的上下文去读写上一个租户的库。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TenantRouter {

    /** 绑定租户时会一并清掉的上下文键，与国标入站清理的集合保持一致。 */
    private static final List<String> TENANT_CONTEXT_KEYS = List.of(
            ContextConstants.TENANT_ID_HEADER,
            ContextConstants.TENANT_BASE_POOL_NAME_HEADER,
            ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER,
            ContextConstants.CURRENT_COMPANY_ID_HEADER,
            ContextConstants.CURRENT_TOP_COMPANY_ID_HEADER,
            ContextConstants.CURRENT_DEPT_ID_HEADER
    );

    private final Jt1078TenantIndexManager jt1078TenantIndexManager;

    /**
     * 按会话绑定租户上下文。
     *
     * <p>首次查 Redis，查到之后记在会话上：心跳、位置汇报这类高频消息不必每条都反查一次索引。
     * 索引在设备建档时写入，一条连接的生命周期内不会改。
     *
     * @param session   当前会话
     * @param simNumber 报文里的终端手机号
     * @return 绑定成功返回 true；索引里没有该手机号返回 false
     */
    public boolean bind(Jt808Session session, String simNumber) {
        if (session != null && session.getTenantId() != null) {
            apply(session.getTenantId(), session.getCreatedOrgId());
            return true;
        }
        Jt1078TenantIndexCacheVO index = resolve(simNumber).orElse(null);
        if (index == null) {
            return false;
        }
        if (session != null) {
            session.bindTenant(index.getTenantId(), index.getCreatedOrgId());
        }
        apply(index.getTenantId(), index.getCreatedOrgId());
        return true;
    }

    /**
     * 按手机号绑定租户上下文（没有会话可用时，例如连接关闭后的收尾）。
     *
     * @param simNumber 终端手机号
     * @return 绑定成功返回 true
     */
    public boolean bind(String simNumber) {
        return bind(null, simNumber);
    }

    /**
     * 查索引但不改上下文。
     *
     * @param simNumber 终端手机号
     * @return 索引项；未建索引或索引项缺租户返回 {@link Optional#empty()}
     */
    public Optional<Jt1078TenantIndexCacheVO> resolve(String simNumber) {
        if (StrUtil.isBlank(simNumber)) {
            return Optional.empty();
        }
        Optional<Jt1078TenantIndexCacheVO> found = jt1078TenantIndexManager.resolve(simNumber);
        if (found.isEmpty()) {
            log.warn("[JT808 租户路由] 手机号 {} 不在租户索引里。设备要先在平台建档；"
                    + "如果设备是这次改造之前建的，等一轮索引重建任务补齐即可。", simNumber);
            return Optional.empty();
        }
        Jt1078TenantIndexCacheVO index = found.get();
        if (index.getTenantId() == null || index.getTenantId() <= 0) {
            log.error("[JT808 租户路由] 手机号 {} 的索引项缺少 tenantId，无法路由，等待索引重建修正", simNumber);
            return Optional.empty();
        }
        return Optional.of(index);
    }

    /**
     * 清理本线程上的租户上下文。
     *
     * <p>只清租户相关的键，不动本次处理创建的 traceId——与国标入站的清理范围一致。
     */
    public void clear() {
        TENANT_CONTEXT_KEYS.forEach(key -> {
            ContextUtil.getLocalMap().remove(key);
            MDC.remove(key);
        });
    }

    private void apply(Long tenantId, Long createdOrgId) {
        ContextUtil.setTenantId(String.valueOf(tenantId));
        // 组织标识随索引原样携带、只用于写入审计。内置超管的组织标识本身就是 0，
        // 按正数要求会把它名下的终端挡在注册之外，所以这里不校验取值。
        ContextUtil.setCurrentCompanyId(createdOrgId);
        ContextUtil.setCurrentDeptId(createdOrgId);
    }
}
