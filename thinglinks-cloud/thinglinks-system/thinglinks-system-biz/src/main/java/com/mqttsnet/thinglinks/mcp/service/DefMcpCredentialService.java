package com.mqttsnet.thinglinks.mcp.service;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialCreateResultVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.mcp.vo.save.DefMcpCredentialSaveVO;
import com.mqttsnet.thinglinks.mcp.vo.update.DefMcpCredentialUpdateVO;

import java.util.List;

/**
 * <p>
 * 业务接口
 * MCP接入凭证
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
public interface DefMcpCredentialService extends SuperService<Long, DefMcpCredential> {

    /**
     * 新建凭证，归属当前登录用户与当前租户。
     * 明文凭证仅在返回值中出现一次，服务端只保存哈希。
     *
     * @param saveVO 表单
     * @return 含明文凭证的结果
     */
    DefMcpCredentialCreateResultVO create(DefMcpCredentialSaveVO saveVO);

    /**
     * 改名。有效期与凭证本身签发后不可变，启停用走 {@link #updateStatus}。
     * 只能操作当前登录用户在当前租户下的凭证。
     *
     * @param updateVO 表单
     * @return 是否成功
     */
    boolean updateCredential(DefMcpCredentialUpdateVO updateVO);

    /**
     * 启用或禁用凭证
     *
     * @param id     主键
     * @param status 目标状态
     * @return 是否成功
     */
    boolean updateStatus(Long id, Boolean status);

    /**
     * 查询当前登录用户在当前租户下的凭证
     *
     * @return 凭证列表
     */
    List<DefMcpCredential> listCurrent();

    /**
     * 查询凭证详情，含脱敏凭证串
     *
     * @param id 主键
     * @return 凭证
     */
    DefMcpCredential detail(Long id);

    /**
     * 删除当前登录用户在当前租户下的凭证
     *
     * @param id 主键
     * @return 是否成功
     */
    boolean deleteCurrent(Long id);

    /**
     * 校验明文凭证，供网关调用。
     * 凭证不存在、已禁用或已过期时返回 null。
     *
     * @param plainCredential 明文凭证
     * @return 凭证，校验不通过返回 null
     */
    DefMcpCredential verify(String plainCredential);

    /**
     * 把凭证还原成完整身份，供网关重建请求上下文。
     *
     * <p>凭证只记录 userId 与 tenantId，员工、组织、部门按这两者现查，
     * 与登录时的取值口径保持一致，避免签发时的快照随人员调动过期。
     *
     * @param credential 已校验通过的凭证
     * @return 身份快照
     */
    DefMcpCredentialIdentityResultVO resolveIdentity(DefMcpCredential credential);

    /**
     * 记录凭证的最后使用时间与来源IP
     *
     * @param id 主键
     * @param ip 来源IP
     */
    void markUsed(Long id, String ip);
}
