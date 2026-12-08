package com.mqttsnet.thinglinks.base.service.system;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.base.entity.system.BaseOperationLog;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogResultVO;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * <p>
 * 业务接口
 * 操作日志
 * </p>
 *
 * @author mqttsnet
 * @date 2021-11-08
 */
public interface BaseOperationLogService extends SuperService<Long, BaseOperationLog> {
    /**
     * 清理日志
     *
     * @param clearBeforeTime 多久之前的
     * @param clearBeforeNum  多少条
     * @return 是否成功
     */
    boolean clearLog(LocalDateTime clearBeforeTime, Integer clearBeforeNum);


    /**
     * 根据id查询详情
     *
     * @param id id
     * @return com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogResultVO
     * @author mqttsnet
     * @date 2022/10/13 10:31 AM
     * @create [2022/10/13 10:31 AM ] [mqttsnet] [初始创建]
     */
    BaseOperationLogResultVO getDetail(Long id);

    /**
     * 查询某个用户最近一段时间的操作记录，按时间倒序，已按白名单裁剪。
     *
     * <p>时间窗与条数的缺省值、上限都在实现里收口，避免 boot 直连与 cloud 走 HTTP
     * 两条路径各夹带一份边界值。
     *
     * @param userId 用户ID，对应 created_by
     * @param days   回溯天数，为空或非正数时取缺省值，超过上限时取上限
     * @param limit  返回条数上限，同上
     * @return 操作记录清单，含真实总数与截断标记
     */
    SelfHistory findSelfHistory(Long userId, Integer days, Integer limit);

    /**
     * 时间窗查询结果。{@code since} 是服务端裁剪后实际生效的窗口起点。
     *
     * @param since 实际生效的窗口起点
     * @param page  分页结果，{@code total} 为窗口内真实条数
     */
    record SelfHistory(LocalDateTime since, IPage<BaseOperationLog> page) {
    }

    /**
     * 查企业范围内的操作记录，回答「这个配置是谁改的」。
     *
     * <p>与 {@link #findSelfHistory(Long, Integer, Integer)} 的唯一区别是<b>不限定操作人</b>——
     * 那条按 createdBy 锁定本人，这条按调用者的数据范围。
     *
     * <p><b>操作人不在 user_name 上</b>：这个字段建表时就有，但平台从来没往里写过值（该字段始终为空串），
     * 真正的操作人落在 {@code created_by} 里。所以按人筛必须先把姓名翻成 userId 再按 createdBy 过滤——
     * 直接 {@code like user_name} 语法上完全成立、永远返回 0 条，
     * 会把「查无此人」静默说成「这个人什么都没做」。
     *
     * <p>姓名从 {@code base_employee.real_name} 取：它和 {@code base_operation_log} 同库，
     * 且<b>未加密</b>，所以是这条链路上唯一真的能搜的人名字段
     * （{@code def_user} 的 username / nickName 全是密文，搜不了）。
     *
     * <p><b>性能注意</b>：{@code base_operation_log} 目前只有主键、没有二级索引，
     * 所以「按 start_time 过滤 + 按 start_time 倒序」是全表扫加 filesort。
     * 这里把条数下推到 SQL 只能限制回传量，限制不了扫描量，
     * 表大了要补 {@code (start_time)} 与 {@code (created_org_id, start_time)} 索引。
     *
     * @param operator    操作人姓名关键字，模糊匹配，可空
     * @param description 操作描述关键字，模糊匹配，可空
     * @param type        日志类型（OPT 正常 / EX 异常），可空
     * @param days        回溯天数，可空取缺省
     * @param limit       返回条数上限，可空取缺省
     */
    AuditHistory findAuditHistory(String operator, String description, String type, Integer days, Integer limit);

    /**
     * 审计查询结果：起点 + 分页 + 操作人姓名。与 {@link SelfHistory} 同形，分开是因为语义不同
     * （一个是「我做过什么」，一个是「谁做过什么」），合并会让调用方分不清范围。
     *
     * @param operatorNames  userId 到姓名的映射，用来把 createdBy 翻成人名；解析不到的人不进这张表
     * @param operatorMatched 按人筛时有没有匹配到人。<b>false 表示「查无此人」而不是「这个人没动过」</b>，
     *                        两者都是 0 条记录，但结论完全相反
     */
    record AuditHistory(LocalDateTime since, IPage<BaseOperationLog> page,
                        Map<Long, String> operatorNames, boolean operatorMatched) {
    }
}
