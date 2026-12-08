package com.mqttsnet.thinglinks.oauth.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.oauth.api.StpPermissionApi;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;

import java.util.List;

/**
 * 远程实现：调 oauth 服务的 inner 接口取权限。
 *
 * @author mqttsnet
 */
@Service
@RequiredArgsConstructor
public class StpPermissionFacadeImpl implements StpPermissionFacade {

    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private StpPermissionApi stpPermissionApi;

    @Override
    public List<String> findPermissionCodes(Long tenantId, Long employeeId) {
        return data(stpPermissionApi.findPermissionCodes(tenantId, employeeId));
    }

    @Override
    public List<String> findRoleCodes(Long employeeId) {
        return data(stpPermissionApi.findRoleCodes(employeeId));
    }

    /**
     * 这条<b>不走 {@link #data} 的抛异常语义</b>：那套是给鉴权链路用的（取不到权限必须抛，
     * 否则会被当成"确实没权限"缓存住把人锁在门外）。反查权限持有者是诊断查询，
     * 取不到就让上层按失败提示，不该影响鉴权那条路径的约定。
     */
    @Override
    public PermissionHolderMcpResultVO findPermissionHolders(Long tenantId, String permissionCode) {
        R<PermissionHolderMcpResultVO> result = stpPermissionApi.findPermissionHolders(tenantId, permissionCode);
        return result == null ? null : result.getData();
    }

    /**
     * 取数失败一律抛出，交由调用方按无权限处理并跳过缓存。
     *
     * <p>不能把失败响应静默转成空集合：调用方 {@code StpInterfaceServiceImpl} 用异常来区分
     * "确实没有权限"与"这次没取到"，前者可以缓存，后者缓存了就会把用户锁在门外整个 TTL。
     * 服务端返回的业务失败与熔断降级（{@code StpPermissionApiFallback}）在这里是同一条路径。
     */
    private static List<String> data(R<List<String>> r) {
        if (r == null) {
            throw new IllegalStateException("鉴权取数返回空响应");
        }
        if (!r.getIsSuccess()) {
            throw new IllegalStateException("鉴权取数失败：code=" + r.getCode() + ", msg=" + r.getMsg());
        }
        return r.getData() == null ? List.of() : r.getData();
    }
}
