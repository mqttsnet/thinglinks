package com.mqttsnet.thinglinks.system.service.tenant.impl;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.base.service.impl.SuperCacheServiceImpl;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.AppendixType;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.file.service.AppendixService;
import com.mqttsnet.thinglinks.model.enumeration.system.DefTenantStatusEnum;
import com.mqttsnet.thinglinks.model.enumeration.system.TenantConnectTypeEnum;
import com.mqttsnet.thinglinks.model.vo.save.AppendixSaveVO;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenantDatasourceConfigRel;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.enumeration.tenant.DefTenantRegisterTypeEnum;
import com.mqttsnet.thinglinks.system.manager.application.DefTenantApplicationRelManager;
import com.mqttsnet.thinglinks.system.manager.application.DefTenantResourceRelManager;
import com.mqttsnet.thinglinks.system.manager.tenant.DefTenantDatasourceConfigRelManager;
import com.mqttsnet.thinglinks.system.manager.tenant.DefTenantManager;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.strategy.InitSystemContext;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantResultVO;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefTenantInitVO;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefTenantSaveVO;
import com.mqttsnet.thinglinks.system.vo.update.tenant.DefTenantUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * <p>
 * 业务实现类
 * 企业
 * </p>
 *
 * @author mqttsnet
 * @date 2021-09-13
 */
@Slf4j
@Service
@DS(DsConstant.DEFAULTS)
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DefTenantServiceImpl extends SuperCacheServiceImpl<DefTenantManager, Long, DefTenant> implements DefTenantService {
    private static final Set<String> APPLICATION_FIELDS = Set.of("name", "abbreviation", "creditCode",
            "contactPerson", "contactPhone", "contactEmail", "provinceId", "provinceName", "cityId",
            "cityName", "districtId", "districtName", "address", "describe");
    private static final Set<String> EDITABLE = Set.of(DefTenantStatusEnum.WAITING.getCode(),
            DefTenantStatusEnum.WITHDRAW.getCode(), DefTenantStatusEnum.REFUSE.getCode());
    private final InitSystemContext initSystemContext;
    private final DefUserService defUserService;
    private final AppendixService appendixService;
    private final DefTenantDatasourceConfigRelManager defTenantDatasourceConfigRelManager;
    private final DefTenantApplicationRelManager defTenantApplicationRelManager;
    private final DefTenantResourceRelManager defTenantResourceRelManager;


    @Override
    public boolean check(String tenantCode) {
        return superManager.count(Wraps.<DefTenant>lbQ().eq(DefTenant::getCode, tenantCode)) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DefTenant register(DefTenantSaveVO defTenantSaveVO) {
        // 1， 保存租户 (默认库)
        Long userId = applicantId();
        DefTenant tenant = applicationFields(defTenantSaveVO);
        tenant.setCreatedBy(userId);
        tenant.setState(true);
        tenant.setStatus(DefTenantStatusEnum.WAITING.getCode());
        tenant.setRegisterType(DefTenantRegisterTypeEnum.REGISTER);
        tenant.setCode(RandomUtil.randomNumbers(8));
        tenant.setReadonly(false);
        DefUser result = defUserService.getByIdCache(userId);
        if (result != null) {
            tenant.setCreatedName(result.getNickName());
        }

        ArgumentAssert.isTrue(superManager.save(tenant), "企业申请保存失败");
        appendixService.save(AppendixSaveVO.build(tenant.getId(), AppendixType.System.DEF__TENANT__LOGO, defTenantSaveVO.getLogo()));
        return tenant;
    }

    private Long applicantId() {
        Long userId = StpUtil.getLoginIdAsLong();
        ArgumentAssert.isTrue(userId > 0 && userId.equals(ContextUtil.getUserId()), "请重新登录后操作");
        return userId;
    }

    private DefTenant applicationFields(Object source) {
        DefTenant tenant = new DefTenant();
        BeanUtil.copyProperties(source, tenant, CopyOptions.create()
                .setPropertiesFilter((field, value) -> APPLICATION_FIELDS.contains(field.getName())));
        return tenant;
    }

    @Override
    public QueryWrap<DefTenant> ownedApplications(QueryWrap<DefTenant> query) {
        query.lambda().eq(DefTenant::getCreatedBy, applicantId())
                .eq(DefTenant::getRegisterType, DefTenantRegisterTypeEnum.REGISTER);
        return query;
    }

    private String lockApplication(Long id) {
        String status = superManager.lockApplicationStatus(id, applicantId());
        ArgumentAssert.notNull(status, "企业申请不存在或无权操作");
        ArgumentAssert.isTrue(EDITABLE.contains(status), "企业申请已进入审核后的流程");
        return status;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DefTenant updateApplication(DefTenantUpdateVO application) {
        Long id = application.getId();
        lockApplication(id);
        DefTenant patch = applicationFields(application);
        patch.setId(id);
        ArgumentAssert.isTrue(superManager.updateById(patch), "企业申请修改失败");
        appendixService.save(AppendixSaveVO.build(id, AppendixType.System.DEF__TENANT__LOGO, application.getLogo()));
        superManager.delCache(id);
        return superManager.getById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteApplications(List<Long> ids) {
        ArgumentAssert.notEmpty(ids, "请选择待删除的申请");
        ArgumentAssert.isTrue(ids.stream().allMatch(id -> id != null && id > 0), "企业申请编号无效");
        List<Long> selected = List.copyOf(new TreeSet<>(ids));
        selected.forEach(this::lockApplication);
        ArgumentAssert.isTrue(removeByIds(selected), "企业申请删除失败");
        appendixService.removeByBizId(selected, AppendixType.System.DEF__TENANT__LOGO);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean changeApplicationStatus(Long id, String status) {
        boolean withdraw = DefTenantStatusEnum.WITHDRAW.eq(status);
        ArgumentAssert.isTrue(withdraw || DefTenantStatusEnum.WAITING.eq(status), "申请人只能撤回或重新发起审核");
        String previous = lockApplication(id);
        if (status.equals(previous)) {
            return true;
        }
        ArgumentAssert.isTrue(!withdraw || DefTenantStatusEnum.WAITING.eq(previous), "仅待审核的申请可以撤回");
        boolean changed = superManager.update(Wraps.<DefTenant>lbU().eq(DefTenant::getId, id)
                .eq(DefTenant::getStatus, previous).set(DefTenant::getStatus, status)
                .set(DefTenant::getReviewComments, null));
        ArgumentAssert.isTrue(changed, "申请状态已变更，请刷新");
        superManager.delCache(id);
        return true;
    }

    @Override
    protected <SaveVO> DefTenant saveBefore(SaveVO saveVO) {
        DefTenantSaveVO defTenantSaveVO = (DefTenantSaveVO) saveVO;
        // 1， 保存租户 (默认库)
        DefTenant tenant = BeanPlusUtil.toBean(defTenantSaveVO, DefTenant.class);
        tenant.setStatus(DefTenantStatusEnum.WAIT_INIT_SCHEMA.getCode());
        tenant.setRegisterType(DefTenantRegisterTypeEnum.CREATE);
        tenant.setReadonly(false);
        if (StrUtil.isEmpty(tenant.getCreatedName())) {
            DefUser result = defUserService.getByIdCache(ContextUtil.getUserId());
            if (result != null) {
                tenant.setCreatedName(result.getNickName());
            }
        }
        return tenant;
    }

    @Override
    protected <SaveVO> void saveAfter(SaveVO saveVO, DefTenant defTenant) {
        DefTenantSaveVO defTenantSaveVO = (DefTenantSaveVO) saveVO;
        appendixService.save(AppendixSaveVO.build(defTenant.getId(), AppendixType.System.DEF__TENANT__LOGO, defTenantSaveVO.getLogo()));

    }

    @Override
    protected <UpdateVO> void updateAfter(UpdateVO updateVO, DefTenant defTenant) {
        DefTenantUpdateVO defTenantUpdateVO = (DefTenantUpdateVO) updateVO;
        appendixService.save(AppendixSaveVO.build(defTenant.getId(), AppendixType.System.DEF__TENANT__LOGO, defTenantUpdateVO.getLogo()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean initData(DefTenantInitVO tenantConnect) {
        boolean changed = superManager.update(Wraps.<DefTenant>lbU().eq(DefTenant::getId, tenantConnect.getId())
                .eq(DefTenant::getStatus, DefTenantStatusEnum.WAIT_INIT_SCHEMA.getCode())
                .set(DefTenant::getStatus, DefTenantStatusEnum.WAIT_INIT_DATASOURCE.getCode())
                .set(DefTenant::getConnectType, tenantConnect.getConnectType()));
        ArgumentAssert.isTrue(changed, "企业状态已变更，请刷新后再初始化");
        initialize(tenantConnect);
        return true;
    }

    private void initialize(DefTenantInitVO config) {
        ArgumentAssert.isTrue(initSystemContext.initData(config), "企业初始化失败");
        defTenantApplicationRelManager.grantGeneralApplication(config.getId());
        superManager.delCache(config.getId());
        superManager.delNormalCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean delete(List<Long> ids) {
        appendixService.removeByBizId(ids, AppendixType.System.DEF__TENANT__LOGO);
        defTenantDatasourceConfigRelManager.remove(Wraps.<DefTenantDatasourceConfigRel>lbQ().in(DefTenantDatasourceConfigRel::getTenantId, ids));
        defTenantApplicationRelManager.deleteByTenantId(ids);
        defTenantResourceRelManager.deleteByTenantId(ids);
        boolean removed = removeByIds(ids);
        superManager.delNormalCache();
        return removed;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteAll(List<Long> ids) {
        appendixService.removeByBizId(ids, AppendixType.System.DEF__TENANT__LOGO);
        removeByIds(ids);
        superManager.delNormalCache();
        defTenantDatasourceConfigRelManager.remove(Wraps.<DefTenantDatasourceConfigRel>lbQ().in(DefTenantDatasourceConfigRel::getTenantId, ids));
        defTenantApplicationRelManager.deleteByTenantId(ids);
        defTenantResourceRelManager.deleteByTenantId(ids);
        return initSystemContext.delete(ids);
    }

    @Override
    public List<DefTenant> findNormalTenant() {
        return superManager.listNormal();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateStatus(Long id, String status, String reviewComments) {
        ArgumentAssert.notNull(id, "请传递正确的企业ID");
        ArgumentAssert.notNull(status, "请传递正确的状态值");

        boolean agree = DefTenantStatusEnum.AGREED.eq(status);
        boolean activate = DefTenantStatusEnum.NORMAL.eq(status);
        ArgumentAssert.isTrue(agree || activate || DefTenantStatusEnum.REFUSE.eq(status), "不支持的审核状态");
        List<String> from = activate
                ? List.of(DefTenantStatusEnum.WAIT_INIT_DATASOURCE.getCode(), DefTenantStatusEnum.AGREED.getCode())
                : List.of(DefTenantStatusEnum.WAITING.getCode());
        String next = agree ? DefTenantStatusEnum.WAIT_INIT_DATASOURCE.getCode() : status;
        boolean changed = superManager.update(Wraps.<DefTenant>lbU().eq(DefTenant::getId, id)
                .in(DefTenant::getStatus, from).set(DefTenant::getStatus, next)
                .set(!activate, DefTenant::getReviewComments, reviewComments));
        ArgumentAssert.isTrue(changed, "企业状态已变更，请刷新后重试");
        if (agree) {
            DefTenantInitVO config = new DefTenantInitVO();
            config.setConnectType(TenantConnectTypeEnum.SYSTEM);
            config.setId(id);
            initialize(config);
        } else {
            superManager.delCache(id);
            superManager.delNormalCache();
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateState(Long id, Boolean state) {
        ArgumentAssert.notNull(id, "请选择正确的企业进行修改");
        ArgumentAssert.notNull(state, "请传递正确的状态值");
        // 演示环境专用标识，用于WriteInterceptor拦截器判断演示环境需要禁止用户执行sql，若您无需搭建演示环境，可以删除下面一行代码
        ContextUtil.setStop();
        boolean update = superManager.update(Wraps.<DefTenant>lbU().set(DefTenant::getState, state).eq(DefTenant::getId, id));
        superManager.delCache(id);
        return update;
    }

    @Override
    public List<DefTenantResultVO> listTenantByUserId(Long userId) {
        return superManager.listTenantByUserId(userId);
    }

}
