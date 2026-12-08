package com.mqttsnet.thinglinks.service.linkage;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.basic.condition.model.dto.ConditionInfoDTO;
import com.mqttsnet.basic.condition.model.dto.ConditionParamResult;
import com.mqttsnet.basic.condition.model.dto.SingleConditionDTO;
import com.mqttsnet.basic.condition.operator.ConditionOperator;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionWithRuleDTO;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleConditionPageQuery;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionResultVO;
import com.mqttsnet.thinglinks.vo.save.linkage.RuleConditionSaveVO;
import com.mqttsnet.thinglinks.vo.update.linkage.RuleConditionUpdateVO;

import java.util.List;


/**
 * <p>
 * 业务接口
 * 规则条件表
 * </p>
 *
 * @author mqttsnet
 * @date 2023-07-19 23:36:30
 * @create [2023-07-19 23:36:30] [mqttsnet]
 */
public interface RuleConditionService extends SuperService<Long, RuleCondition> {

    /**
     * 保存规则条件表
     *
     * @param saveVO
     * @return
     */
    RuleCondition saveRuleCondition(RuleConditionSaveVO saveVO);

    /**
     * 修改规则条件表
     *
     * @param updateVO
     * @return
     */
    RuleCondition updateRuleCondition(RuleConditionUpdateVO updateVO);

    /**
     * 删除规则条件表
     *
     * @param id
     * @return
     */
    Boolean deleteRuleCondition(Long id);


    /**
     * Retrieve all available condition operators.
     *
     * @return A list of all condition operators.
     */
    List<ConditionOperator> getAllOperator();

    /**
     * Retrieve all available condition operator connectors.
     *
     * @return A list of all condition operator connectors.
     */
    List<ConditionOperator> getAllOperatorConnect();

    /**
     * Validate the provided conditions.
     *
     * @param condition List of conditions to validate.
     * @return `true` if validation is successful, otherwise an exception will be thrown.
     */
    boolean check(List<ConditionInfoDTO> condition);

    /**
     * Flatten the conditions to get only single conditions.
     *
     * @param conditionInfos List of condition info.
     * @return A list of flattened single conditions.
     */
    List<SingleConditionDTO> selectSingleCondition(List<ConditionInfoDTO> conditionInfos);

    /**
     * Extract variable parameters from the conditions.
     *
     * @param conditionInfos List of condition info.
     * @return A list of extracted variable parameters.
     */
    List<ConditionParamResult> selectVariableParam(List<ConditionInfoDTO> conditionInfos);

    /**
     * Determine if the provided conditions are of single condition structure.
     *
     * @param conditionInfos List of condition info.
     * @return `true` if it's a single condition, `false` otherwise.
     */
    boolean isSingleCondition(List<ConditionInfoDTO> conditionInfos);

    /**
     * Translate the provided conditions into a human-readable format.
     *
     * @param condition List of conditions.
     * @return A string representation of the conditions in a human-readable format.
     */
    String transfer(List<ConditionInfoDTO> condition);


    /**
     * Saves the rule condition action.
     *
     * @param saveVO Data object containing the rule conditions to save.
     * @return Returns the result of the saved rule condition action.
     */
    RuleConditionResultVO saveRuleConditionAction(RuleConditionSaveVO saveVO);

    /**
     * Updates the rule condition action.
     *
     * @param updateVO Data object containing the rule conditions to update.
     * @return Returns the result of the updated rule condition action.
     */
    RuleConditionResultVO updateRuleConditionAction(RuleConditionUpdateVO updateVO);

    /**
     * Retrieves a list of rule conditions based on the provided query criteria.
     *
     * @param query The query conditions encapsulated in {@link RuleConditionPageQuery}.
     * @return A list of {@link RuleConditionResultVO} entities that match the provided query.
     */
    List<RuleConditionResultVO> getRuleConditionList(RuleConditionPageQuery query);

    /**
     * 按产品 / 设备 / 规则维度查条件，并带出各自所属的规则。
     *
     * <p>产品与设备埋在 {@code conditionScheme} 这段 JSON 里，SQL 过滤不到，只能加载后逐条解析比对；
     * 实现会先用 {@code conditionScheme LIKE} 在 DB 侧粗筛以免全表扫，再精确校验。
     *
     * <p>条件的 {@code deviceIdentification} 为空表示作用于该产品下全部设备，按设备筛时同样命中——
     * 漏掉它们会让调用方以为「没有规则在盯这台设备」。
     *
     * @param productIdentification 产品标识，可空
     * @param deviceIdentification  设备标识，可空
     * @param ruleIdentification    规则标识，可空
     * @param limit                 返回条数上限，多取一条用于判断是否被截断
     * @return 条件与所属规则的配对清单；规则被删而条件残留时 rule 为空
     */
    List<RuleConditionWithRuleDTO> findConditionsByScope(String productIdentification,
                                                        String deviceIdentification,
                                                        String ruleIdentification,
                                                        int limit);

}


