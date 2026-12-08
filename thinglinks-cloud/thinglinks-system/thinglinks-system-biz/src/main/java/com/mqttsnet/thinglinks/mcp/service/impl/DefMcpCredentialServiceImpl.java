package com.mqttsnet.thinglinks.mcp.service.impl;

import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import java.util.stream.Collectors;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.Arrays;
import com.mqttsnet.thinglinks.common.constant.McpScope;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.cache.repository.CacheOps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.common.cache.tenant.system.McpCredentialIdentityCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.utils.McpCredentialHasher;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.manager.DefMcpCredentialManager;
import com.mqttsnet.thinglinks.mcp.service.DefMcpCredentialService;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialCreateResultVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.model.enumeration.base.UserStatusEnum;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.facade.LoginIdentityFacade;
import com.mqttsnet.thinglinks.mcp.vo.save.DefMcpCredentialSaveVO;
import com.mqttsnet.thinglinks.mcp.vo.update.DefMcpCredentialUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 业务实现类
 * MCP接入凭证
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@DS(DsConstant.DEFAULTS)
@Slf4j
@RequiredArgsConstructor
@Service
@Transactional(readOnly = true)
public class DefMcpCredentialServiceImpl extends SuperServiceImpl<DefMcpCredentialManager, Long, DefMcpCredential>
        implements DefMcpCredentialService {

    private final LoginIdentityFacade loginIdentityFacade;

    private final CacheOps cacheOps;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DefMcpCredentialCreateResultVO create(DefMcpCredentialSaveVO saveVO) {
        Long userId = currentUserId();
        Long tenantId = currentTenantId();

        String plainCredential = McpConstant.CREDENTIAL_PREFIX
                + RandomUtil.randomString(McpConstant.CREDENTIAL_RANDOM_LENGTH);

        // 只记归属，不冗余组织与部门：那些值会随人员调动变化，签发时的快照会过期
        DefMcpCredential credential = DefMcpCredential.builder()
                .userId(userId)
                .tenantId(tenantId)
                .name(StrUtil.isBlank(saveVO.getName()) ? defaultName() : saveVO.getName())
                .credentialHash(hash(plainCredential))
                .credentialCipher(plainCredential)
                .status(Boolean.TRUE)
                .scope(normalizeScope(saveVO.getScope()))
                .expireTime(saveVO.getExpireTime())
                .remark(saveVO.getRemark())
                .build();
        // 走 Manager 保存，主键回填在 credential 上；SuperServiceImpl.save 会复制出新对象，取不到回填的主键
        superManager.save(credential);

        return DefMcpCredentialCreateResultVO.builder()
                .id(credential.getId())
                .name(credential.getName())
                .credential(plainCredential)
                .expireTime(credential.getExpireTime())
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateCredential(DefMcpCredentialUpdateVO updateVO) {
        DefMcpCredential credential = loadOwned(updateVO.getId());
        credential.setName(updateVO.getName());
        credential.setScope(normalizeScope(updateVO.getScope()));
        boolean updated = superManager.updateById(credential);
        // 无条件清缓存,不按「这次改的字段影响不影响授权」来判断。
        // 改名多清一次的代价是一次回源;漏清一次的代价是最长一个 TTL 的越权窗口,
        // 而「已经改了」与「实际还是旧的」之间的窗口最难排查
        evictIdentity(credential);
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateStatus(Long id, Boolean status) {
        DefMcpCredential credential = loadOwned(id);
        credential.setStatus(status);
        boolean updated = superManager.updateById(credential);
        // 禁用必须立即生效。不清缓存的话，被禁用的凭证还能继续用满一个 TTL——
        // 而管理员点「禁用」时的预期恰恰是「现在就断」
        evictIdentity(credential);
        return updated;
    }

    @Override
    public List<DefMcpCredential> listCurrent() {
        return superManager.listByUserAndTenant(currentUserId(), currentTenantId());
    }

    @Override
    public DefMcpCredential detail(Long id) {
        return loadOwned(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteCurrent(Long id) {
        DefMcpCredential credential = loadOwned(id);
        boolean removed = superManager.removeById(id);
        evictIdentity(credential);
        return removed;
    }

    @Override
    public DefMcpCredential verify(String plainCredential) {
        if (StrUtil.isBlank(plainCredential) || !plainCredential.startsWith(McpConstant.CREDENTIAL_PREFIX)) {
            return null;
        }
        DefMcpCredential credential = superManager.getByHash(hash(plainCredential));
        if (credential == null || !Boolean.TRUE.equals(credential.getStatus())) {
            return null;
        }
        if (credential.getExpireTime() != null && credential.getExpireTime().isBefore(LocalDateTime.now())) {
            return null;
        }
        return credential;
    }

    @Override
    public DefMcpCredentialIdentityResultVO resolveIdentity(DefMcpCredential credential) {
        // 员工与组织按 userId + tenantId 现查，并复用登录时的员工/企业状态判定：
        // 人员调动、员工被禁用、企业被禁用或过期后，凭证必须随之失效
        String version;
        try {
            version = UserSessionVersion.current(credential.getUserId());
        } catch (RuntimeException e) {
            // 会话缓存故障时仍可直接查库，返回的身份不能命中版本校验。
            version = null;
        }
        R<LoginIdentityResultVO> result = loginIdentityFacade.resolve(credential.getUserId(), credential.getTenantId());
        if (!Boolean.TRUE.equals(result.getIsSuccess()) || result.getData() == null) {
            return null;
        }
        LoginIdentityResultVO identity = result.getData();
        if (!UserStatusEnum.NORMAL.getValue().equals(identity.getUserStatus())) {
            log.warn("[mcp] 凭证持有人状态异常，拒绝放行 credentialId={}, userStatus={}",
                    credential.getId(), identity.getUserStatus());
            return null;
        }
        return DefMcpCredentialIdentityResultVO.builder()
                .credentialId(credential.getId())
                .userId(identity.getUserId())
                .accountVersion(version)
                .tenantId(identity.getTenantId())
                .employeeId(identity.getEmployeeId())
                .employeeVersion(identity.getEmployeeVersion())
                .companyId(identity.getCurrentCompanyId())
                .topCompanyId(identity.getCurrentTopCompanyId())
                .deptId(identity.getCurrentDeptId())
                // 作用域取自凭证本身,不随人员或组织变化
                .scope(credential.getScope())
                .build();
    }

    /**
     * 记录最后使用时间。
     *
     * <p>{@code @Async} 不是可有可无的优化：这是一次<b>写</b>，而校验是每个 MCP 请求的必经之路。
     * 同步做的话，一个纯读的鉴权动作要等一次数据库写提交才能返回。
     * 审计字段晚几十毫秒落库没有影响，让鉴权多等一个 RTT 有。
     *
     * <p>走的是 {@code DefaultAsyncTaskConfig} 的共享线程池，满了按 CallerRuns 退回调用线程，
     * 所以最坏情况退化成原来的同步行为，不会丢记录。
     * 类上的 {@code @DS} 是静态库名，不依赖 ThreadLocal，换线程执行是安全的。
     */
    @Async
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markUsed(Long id, String ip) {
        superManager.updateLastUsed(id, ip);
    }

    /**
     * 清掉该凭证在网关侧的身份缓存。
     *
     * <p>缓存键按凭证摘要建，摘要就存在实体上，所以这里不需要明文——
     * 也拿不到明文，它签发之后就只有用户手里有。
     */
    private void evictIdentity(DefMcpCredential credential) {
        if (credential == null || StrUtil.isBlank(credential.getCredentialHash())) {
            return;
        }
        cacheOps.del(McpCredentialIdentityCacheKeyBuilder.builder(credential.getCredentialHash()));
    }


    /**
     * 归一化并校验用户勾选的作用域。
     *
     * <p>三件事：
     * <ul>
     *   <li>空值一律落成 {@code *}。库里那一列非空，代码里就只需要处理一种「全部」的写法——
     *       null / 空串 / {@code *} 三种并存时，漏判一种就是一次越权或一次误拒</li>
     *   <li>勾满全部时也存 {@code *} 而不是九个码的枚举。将来加了第十个域，
     *       存 {@code *} 的自动获得，存枚举的不会——而界面上九个框都是勾着的，
     *       用户没有任何办法看出自己少了一个</li>
     *   <li>认不出的码直接拒绝。不拒的话用户以为勾上了，运行时却被忽略，
     *       表现是「这个能力怎么开不了」，而控制台显示得明明白白</li>
     * </ul>
     */
    private String normalizeScope(String scope) {
        if (StrUtil.isBlank(scope) || McpScope.ALL.equals(scope.trim())) {
            return McpScope.ALL;
        }
        Set<String> codes = Arrays.stream(scope.split(","))
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        String unknown = codes.stream().filter(code -> !McpScope.KNOWN.contains(code))
                .collect(Collectors.joining("、"));
        ArgumentAssert.isTrue(unknown.isEmpty(), "不存在的作用域：{}", unknown);
        ArgumentAssert.notEmpty(codes, "作用域不能为空，至少勾选一项，或选择全部");
        return codes.containsAll(McpScope.KNOWN) ? McpScope.ALL : String.join(",", codes);
    }

    /**
     * 取出凭证并确认归属当前登录用户与当前租户，避免跨用户或跨租户操作。
     */
    private DefMcpCredential loadOwned(Long id) {
        DefMcpCredential credential = getById(id);
        ArgumentAssert.notNull(credential, "凭证不存在");
        ArgumentAssert.isTrue(currentUserId().equals(credential.getUserId())
                && currentTenantId().equals(credential.getTenantId()), "无权操作该凭证");
        return credential;
    }

    private Long currentUserId() {
        Long userId = ContextUtil.getUserId();
        ArgumentAssert.notNull(userId, "无法获取当前登录用户");
        return userId;
    }

    private Long currentTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        return tenantId;
    }

    private String defaultName() {
        return "MCP-" + LocalDate.now();
    }

    private String hash(String plainCredential) {
        return McpCredentialHasher.hash(plainCredential);
    }
}
