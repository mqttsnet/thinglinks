package com.mqttsnet.thinglinks.oauth.facade;

import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;

import java.util.List;

/**
 * 鉴权所需的权限码与角色码查询。
 *
 * <p>供网关的 Sa-Token {@code StpInterface} 使用：网关自身不连业务库，
 * 由本契约向 oauth 服务取数，实现由部署形态决定（内嵌 or 远程）。
 *
 * <p>入参为显式身份而非依赖上下文透传：调用发生在鉴权链路上，
 * 此时身份已由网关解析完毕，传参比让远端重新解析更直接，也更好测。
 *
 * @author mqttsnet
 */
public interface StpPermissionFacade {

    /**
     * 查员工的权限码集合。
     *
     * @param tenantId   租户id
     * @param employeeId 员工id
     * @return 权限码；无权限或身份不完整时返回空集合
     */
    List<String> findPermissionCodes(Long tenantId, Long employeeId);

    /**
     * 查员工的角色码集合。
     *
     * @param employeeId 员工id
     * @return 角色码；无角色时返回空集合
     */
    List<String> findRoleCodes(Long employeeId);

    /**
     * 反查「谁拥有某个权限码」。
     *
     * <p>与 {@link #findPermissionCodes(Long, Long)} 是一对：那条答「我能做什么」，
     * 这条答「谁能做这件事」——权限治理的日常问法是后者。
     *
     * <p>企业已开通该权限时，管理员单独返回；员工可通过个人或组织角色获得该权限。
     *
     * @param tenantId       租户id
     * @param permissionCode 权限码
     * @return 权限持有者；权限码不存在时 permissionExists 为 false
     */
    PermissionHolderMcpResultVO findPermissionHolders(Long tenantId, String permissionCode);
}
