package com.mqttsnet.thinglinks.common.ws.cluster;

import java.util.Objects;

/**
 * WebSocket 连接的归属标识：租户 + 业务标识。
 *
 * <p>租户必须是独立维度而非拼进 {@code principal} 字符串：
 * <ul>
 *   <li>注册表 key 由 {@code CacheKeyBuilder} 构造，租户有专门的段，
 *       与仓内其它缓存 key 一致，按租户扫描与清理才能正常工作；</li>
 *   <li>业务标识（deviceIdentification 等）通常只保证租户内唯一，
 *       若直接拿它当全局 principal，不同租户的同名对象会共用一条路由。</li>
 * </ul>
 *
 * <p>作为 record 同时具备值语义，可直接充当本节点会话表的 Map key。
 *
 * @param tenantId  租户 ID，允许为空表示全局（非租户级）连接
 * @param principal 租户内的业务标识，如 employeeId、deviceIdentification
 * @author mqttsnet
 */
public record WsPrincipal(Long tenantId, String principal) {

    public WsPrincipal {
        Objects.requireNonNull(principal, "principal 不能为空");
    }

    /**
     * 由字符串租户 ID 构造。ws 路径变量取到的租户是字符串，非数字时退化为全局连接。
     */
    public static WsPrincipal of(String tenantId, String principal) {
        Long tenant = null;
        if (tenantId != null && !tenantId.isBlank()) {
            try {
                tenant = Long.valueOf(tenantId.trim());
            } catch (NumberFormatException ignore) {
                // 非数字租户按全局处理，不影响连接建立
            }
        }
        return new WsPrincipal(tenant, principal);
    }
}
