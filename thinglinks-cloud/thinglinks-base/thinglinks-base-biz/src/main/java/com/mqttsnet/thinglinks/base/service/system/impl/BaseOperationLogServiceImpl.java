package com.mqttsnet.thinglinks.base.service.system.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.database.mybatis.conditions.query.LbQueryWrap;
import com.mqttsnet.thinglinks.base.enumeration.system.LogType;
import com.mqttsnet.thinglinks.base.entity.system.BaseOperationLog;
import com.mqttsnet.thinglinks.base.entity.system.BaseOperationLogExt;
import com.mqttsnet.thinglinks.base.manager.system.BaseOperationLogManager;
import com.mqttsnet.thinglinks.base.mapper.system.BaseOperationLogExtMapper;
import com.mqttsnet.thinglinks.base.service.system.BaseOperationLogService;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogResultVO;
import com.mqttsnet.thinglinks.base.vo.save.system.BaseOperationLogSaveVO;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.manager.user.BaseEmployeeManager;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * 业务实现类
 * 操作日志
 * </p>
 *
 * @author mqttsnet
 * @date 2021-11-08
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@DS(DsConstant.BASE_TENANT)
public class BaseOperationLogServiceImpl extends SuperServiceImpl<BaseOperationLogManager, Long, BaseOperationLog> implements BaseOperationLogService {
    /**
     * 本表按租户持续累积且无上限，时间窗与条数上限必须在服务端兜底
     */
    private static final int MAX_DAYS = 180;

    private static final int MAX_LIMIT = 100;

    private static final int DEFAULT_DAYS = 30;

    private static final int DEFAULT_LIMIT = 20;


    private final BaseOperationLogExtMapper baseOperationLogExtMapper;

    private final BaseEmployeeManager baseEmployeeManager;

    @Override
    public BaseOperationLogResultVO getDetail(Long id) {
        BaseOperationLog operationLog = superManager.getById(id);
        BaseOperationLogExt ext = baseOperationLogExtMapper.selectById(id);

        BaseOperationLogResultVO result = BeanUtil.toBean(ext, BaseOperationLogResultVO.class);
        BeanUtil.copyProperties(operationLog, result);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean clearLog(LocalDateTime clearBeforeTime, Integer clearBeforeNum) {
        return superManager.clearLog(clearBeforeTime, clearBeforeNum) > 0;
    }

    /**
     * 覆写父类 save,必须自己带上 @Transactional：
     * 类上是 @Transactional(readOnly = true),Spring 按 "当前方法 → 当前类 → 父类方法" 找事务属性,
     * 覆写方法自身没有注解就会命中类上的只读事务,拿不到父类 SuperServiceImpl.save 的 rollbackFor。
     * 这里 ext 表与主表分两次写入,缺了事务会出现只落一半的日志。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public <SaveVO> BaseOperationLog save(SaveVO saveVO) {
        BaseOperationLogSaveVO logSaveVO = (BaseOperationLogSaveVO) saveVO;
        if (ContextUtil.isEmptyBasePoolNameHeader()) {
            return null;
        }
        if (ContextUtil.isEmptyTenantId()) {
            return null;
        }

        BaseOperationLogExt baseOperationLogExt = BeanUtil.toBean(saveVO, BaseOperationLogExt.class);
        baseOperationLogExtMapper.insert(baseOperationLogExt);
        logSaveVO.setId(baseOperationLogExt.getId());
        return super.save(logSaveVO);
    }

    @Override
    public SelfHistory findSelfHistory(Long userId, Integer days, Integer limit) {
        LocalDateTime since = LocalDateTime.now().minusDays(clamp(days, DEFAULT_DAYS, MAX_DAYS));

        LbQueryWrap<BaseOperationLog> wrap = Wraps.<BaseOperationLog>lbQ()
                .eq(BaseOperationLog::getCreatedBy, userId)
                .ge(BaseOperationLog::getStartTime, since)
                .orderByDesc(BaseOperationLog::getStartTime);

        // 一次分页查询拿到真实总数与截断后的清单，避免 count 与 list 之间不一致
        IPage<BaseOperationLog> page = superManager.page(new Page<>(1, clamp(limit, DEFAULT_LIMIT, MAX_LIMIT)), wrap);
        return new SelfHistory(since, page);
    }

    private static int clamp(Integer value, int fallback, int max) {
        if (value == null || value < 1) {
            return fallback;
        }
        return Math.min(value, max);
    }

    @Override
    public AuditHistory findAuditHistory(String operator, String description, String type,
                                         Integer days, Integer limit) {
        LocalDateTime since = LocalDateTime.now().minusDays(clamp(days, DEFAULT_DAYS, MAX_DAYS));

        // 按人筛先把姓名翻成 userId：操作人落在 created_by 上，user_name 字段平台压根没写过值。
        // 这一步必须在 startDataScope 之前——数据权限是一次性的，任何一次查询都会把它消费掉
        Map<Long, String> matchedOperators = StrUtil.isBlank(operator)
                ? Map.of() : findOperatorsByName(operator);
        if (StrUtil.isNotBlank(operator) && matchedOperators.isEmpty()) {
            // 查无此人。这里直接短路，并把 operatorMatched 标成 false：
            // 「没有人叫这个名字」和「这个人没动过」都是 0 条，但给用户的结论完全相反
            return new AuditHistory(since, new Page<>(1, 0), Map.of(), false);
        }

        // 不按 createdBy 限定到本人：这条回答的是「谁做的」，范围由调用方的数据权限决定
        LbQueryWrap<BaseOperationLog> wrap = Wraps.<BaseOperationLog>lbQ()
                .in(!matchedOperators.isEmpty(), BaseOperationLog::getCreatedBy, matchedOperators.keySet())
                .like(StrUtil.isNotBlank(description), BaseOperationLog::getDescription, description)
                .eq(StrUtil.isNotBlank(type), BaseOperationLog::getType, LogType.match(type, null))
                .ge(BaseOperationLog::getStartTime, since)
                .orderByDesc(BaseOperationLog::getStartTime);

        // 数据权限在这里开而不是在 controller：上面解析操作人的那次查询会先把它吃掉
        DataScopeHelper.startDataScope("base_operation_log");
        // 一次分页查询拿到真实总数与截断后的清单，避免 count 与 list 之间不一致
        IPage<BaseOperationLog> page = superManager.page(new Page<>(1, clamp(limit, DEFAULT_LIMIT, MAX_LIMIT)), wrap);

        return new AuditHistory(since, page, resolveOperatorNames(page.getRecords(), matchedOperators), true);
    }

    /**
     * 按姓名关键字找操作人，返回 userId 到姓名的映射。
     *
     * <p>用 {@code base_employee.real_name}：同库、未加密，是这条链路上唯一能模糊搜的人名字段。
     * 不过滤在职状态——查「离职的人上周改了什么」正是审计要问的。
     */
    private Map<Long, String> findOperatorsByName(String operator) {
        // real_name 上没有索引，这里是全表扫；员工表量级远小于日志表，先不为它建索引
        List<BaseEmployee> employees = baseEmployeeManager.list(Wraps.<BaseEmployee>lbQ()
                .like(BaseEmployee::getRealName, operator)
                .isNotNull(BaseEmployee::getUserId));
        return toNameMap(employees);
    }

    /**
     * 把结果里的 createdBy 批量翻成姓名。按人筛时那批人已经查过了，这里只补剩下的。
     */
    private Map<Long, String> resolveOperatorNames(List<BaseOperationLog> records, Map<Long, String> known) {
        Set<Long> pending = records.stream()
                .map(BaseOperationLog::getCreatedBy)
                .filter(Objects::nonNull)
                .filter(userId -> !known.containsKey(userId))
                .collect(Collectors.toSet());
        if (pending.isEmpty()) {
            return known;
        }

        Map<Long, String> names = new HashMap<>(known);
        names.putAll(toNameMap(baseEmployeeManager.list(
                Wraps.<BaseEmployee>lbQ().in(BaseEmployee::getUserId, pending))));
        return names;
    }

    /**
     * {@code base_employee} 上有 {@code uk_emp_user_id} 唯一约束，一个 userId 只会有一个员工，
     * 所以合并函数正常走不到；留着是不让审计查询因为主数据脏了就整个抛异常。
     */
    private static Map<Long, String> toNameMap(List<BaseEmployee> employees) {
        return employees.stream().collect(Collectors.toMap(
                BaseEmployee::getUserId, BaseEmployee::getRealName, (first, ignored) -> first));
    }
}
