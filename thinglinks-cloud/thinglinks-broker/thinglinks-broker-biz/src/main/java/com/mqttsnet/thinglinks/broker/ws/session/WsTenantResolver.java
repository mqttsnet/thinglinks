package com.mqttsnet.thinglinks.broker.ws.session;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.utils.TenantUtil;
import lombok.experimental.UtilityClass;

/**
 * WS 设备接入的租户解析 ── 接入层会话、Redis session 信息、集群下行路由三处<b>必须落在同一个租户上</b>。
 *
 * <h3>为什么要收成一处</h3>
 * 集群化改造后下行路由键是 {@code WsPrincipal(tenantId, clientId)}(旧的 Kafka 广播不带租户),
 * 租户一旦对不齐,在线校验会判"设备不在线",注册表也查不到目标节点。而链路上原本有三种口径:
 * 连接路径段、{@code clientId} 的 {@code @租户} 后缀(link 认证接口用的就是这个)、下行请求上下文租户。
 *
 * <h3>取值顺序</h3>
 * <ol>
 *   <li>连接路径段传入的租户 ── 设备显式声明,优先采信</li>
 *   <li>{@code clientId} 的 {@code @租户} 后缀 ── 与 link 侧
 *       {@code TenantUtil.extractTenantIdWithDefault} 同源,clientId 由平台生成,一般都带</li>
 *   <li>内置默认租户 ── 两者皆无时兜底,不让连接因为解析不出租户而失败</li>
 * </ol>
 *
 * @author mqttsnet
 */
@UtilityClass
public class WsTenantResolver {

    /**
     * 解析设备会话租户。
     *
     * @param pathTenantId 连接路径段带入的租户,可空
     * @param clientId     设备 clientId(形如 {@code uniqueId@tenantId})
     * @return 租户字符串,恒非空
     */
    public String resolve(String pathTenantId, String clientId) {
        if (StrUtil.isNotBlank(pathTenantId)) {
            return pathTenantId.trim();
        }
        return TenantUtil.extractTenantIdSafely(clientId)
                .orElse(ContextConstants.BUILT_IN_TENANT_ID_STR);
    }

    /**
     * 租户字符串转 Long ── 缓存 key 与集群注册表的租户段都要 Long。
     * <p>非法值退化为 hashCode(保证同一字符串恒定映射到同一 key),空值取 0。
     *
     * @param tenantId 租户字符串
     * @return 租户数值形式
     */
    public Long toLong(String tenantId) {
        if (StrUtil.isBlank(tenantId)) {
            return 0L;
        }
        try {
            return Long.parseLong(tenantId.trim());
        } catch (NumberFormatException e) {
            return (long) tenantId.hashCode();
        }
    }
}
