package com.mqttsnet.thinglinks.service.linkage.impl;

import com.baomidou.dynamic.datasource.annotation.DS;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.condition.model.dto.ConditionInfoDTO;
import com.mqttsnet.basic.condition.model.dto.ConditionParamResult;
import com.mqttsnet.basic.condition.model.dto.SingleConditionDTO;
import com.mqttsnet.basic.condition.operator.ConditionOperator;
import com.mqttsnet.basic.condition.service.ConditionService;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.basic.utils.SnowflakeIdUtil;
import cn.hutool.core.util.StrUtil;
import java.util.Objects;

import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionWithRuleDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionGroupDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.RuleConditionSchemeParser;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleStatusEnum;
import com.mqttsnet.thinglinks.manager.linkage.RuleConditionManager;
import com.mqttsnet.thinglinks.manager.linkage.RuleManager;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionActionService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.linkage.support.RuleConditionThingModelValidator;
import com.mqttsnet.thinglinks.service.linkage.support.RuleTimingJobSynchronizer;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleConditionActionPageQuery;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleConditionPageQuery;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionActionResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionResultVO;
import com.mqttsnet.thinglinks.vo.save.linkage.RuleConditionActionSaveVO;
import com.mqttsnet.thinglinks.vo.save.linkage.RuleConditionSaveVO;
import com.mqttsnet.thinglinks.vo.update.linkage.RuleConditionActionUpdateVO;
import com.mqttsnet.thinglinks.vo.update.linkage.RuleConditionUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * <p>
 * 业务实现类
 * 规则条件表
 * </p>
 *
 * @author mqttsnet
 * @date 2023-07-19 23:36:30
 * @create [2023-07-19 23:36:30] [mqttsnet]
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
@Transactional(rollbackFor = Exception.class)
public class RuleConditionServiceImpl extends SuperServiceImpl<RuleConditionManager, Long, RuleCondition> implements RuleConditionService {

    private final ConditionService conditionService;

    private final RuleConditionActionService ruleConditionActionService;

    private final RuleTimingJobSynchronizer ruleTimingJobSynchronizer;

    private final RuleManager ruleManager;

    private final RuleConditionThingModelValidator thingModelValidator;

    private final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();

    /**
     * 保存规则条件信息
     *
     * @param saveVO
     * @return
     */
    @Override
    public RuleCondition saveRuleCondition(RuleConditionSaveVO saveVO) {
        log.info("saveRuleCondition saveVO:{}", saveVO);
        //校验参数
        checkedRuleConditionSaveVO(saveVO);
        //构建参数
        RuleCondition ruleCondition = builderRuleConditionSaveVO(saveVO);
        //更新
        superManager.save(ruleCondition);
        // 条件集变化后对账定时任务(只有定时触发条件的规则才挂 XXL-Job)
        ruleTimingJobSynchronizer.syncByRuleId(ruleCondition.getRuleId());
        return ruleCondition;
    }

    /**
     * 修改规则条件信息
     *
     * @param updateVO
     * @return
     */
    @Override
    public RuleCondition updateRuleCondition(RuleConditionUpdateVO updateVO) {
        log.info("updateRuleCondition updateVO:{}", updateVO);

        // 参数校验
        checkedRuleConditionUpdateVO(updateVO);

        // 获取原始RuleCondition
        RuleCondition originalRuleCondition = superManager.getById(updateVO.getId());

        // 断言验证
        ArgumentAssert.notNull(originalRuleCondition, "rule not found with id: " + updateVO.getId());

        // 使用BeanPlusUtil来转换更新的属性
        BeanPlusUtil.copyProperties(updateVO, originalRuleCondition);

        // 更新对象
        superManager.updateById(originalRuleCondition);

        // 条件类型/启停可能变化,对账定时任务
        ruleTimingJobSynchronizer.syncByRuleId(originalRuleCondition.getRuleId());

        return originalRuleCondition;
    }


    /**
     * 删除规则条件信息
     *
     * @param id
     * @return
     */
    @Override
    public Boolean deleteRuleCondition(Long id) {
        ArgumentAssert.notNull(id, "id Cannot be null");
        RuleCondition ruleCondition = superManager.getById(id);
        if (null == ruleCondition) {
            throw BizException.wrap("The RuleCondition does not exist");
        }
        Boolean removed = superManager.removeById(id);
        // 删除定时条件后规则可能不再需要调度任务
        ruleTimingJobSynchronizer.syncByRuleId(ruleCondition.getRuleId());
        return removed;
    }

    /**
     * Retrieve all available condition operators.
     *
     * @return A list of all condition operators.
     */
    @Override
    public List<ConditionOperator> getAllOperator() {
        return conditionService.getAllOperator();
    }

    /**
     * Retrieve all available condition operator connectors.
     *
     * @return A list of all condition operator connectors.
     */
    @Override
    public List<ConditionOperator> getAllOperatorConnect() {
        return conditionService.getAllOperatorConnect();
    }

    /**
     * Validate the provided conditions.
     *
     * @param condition List of conditions to validate.
     * @return `true` if validation is successful, otherwise an exception will be thrown.
     */
    @Override
    public boolean check(List<ConditionInfoDTO> condition) {
        return conditionService.check(condition);
    }

    /**
     * Flatten the conditions to get only single conditions.
     *
     * @param conditionInfos List of condition info.
     * @return A list of flattened single conditions.
     */
    @Override
    public List<SingleConditionDTO> selectSingleCondition(List<ConditionInfoDTO> conditionInfos) {
        return conditionService.selectSingleCondition(conditionInfos);
    }


    /**
     * Extract variable parameters from the conditions.
     *
     * @param conditionInfos List of condition info.
     * @return A list of extracted variable parameters.
     */
    @Override
    public List<ConditionParamResult> selectVariableParam(List<ConditionInfoDTO> conditionInfos) {
        return conditionService.selectVariableParam(conditionInfos);
    }


    /**
     * Determine if the provided conditions are of single condition structure.
     *
     * @param conditionInfos List of condition info.
     * @return `true` if it's a single condition, `false` otherwise.
     */
    @Override
    public boolean isSingleCondition(List<ConditionInfoDTO> conditionInfos) {
        return conditionService.isSingleCondition(conditionInfos);
    }

    /**
     * Translate the provided conditions into a human-readable format.
     *
     * @param condition List of conditions.
     * @return A string representation of the conditions in a human-readable format.
     */
    @Override
    public String transfer(List<ConditionInfoDTO> condition) {
        return conditionService.transfer(condition);
    }

    /**
     * Saves the rule condition action.
     *
     * @param saveVO Data object containing the rule conditions to save.
     * @return Returns the result of the saved rule condition action.
     */
    @Override
    public RuleConditionResultVO saveRuleConditionAction(RuleConditionSaveVO saveVO) {

        // save rule condition
        RuleCondition ruleCondition = saveRuleCondition(saveVO);

        List<RuleConditionActionSaveVO> conditionActionSaveVOS = Optional.ofNullable(saveVO.getConditionActionSaveVOS())
                .filter(actionSaveVOS -> !actionSaveVOS.isEmpty())
                .orElseThrow(() -> new BizException("The RuleConditionActionSaveVO does not exist"));

        RuleCondition condition = Optional.ofNullable(superManager.findOneByConditionIdentification(ruleCondition.getConditionIdentification()))
                .orElseThrow(() -> new BizException("RuleCondition with given identification not found"));

        // save rule condition action
        conditionActionSaveVOS.forEach(conditionActionSaveVO -> {
            conditionActionSaveVO.setRuleConditionId(condition.getId());
            ruleConditionActionService.saveRuleConditionAction(conditionActionSaveVO);
        });

        return BeanPlusUtil.toBeanIgnoreError(condition, RuleConditionResultVO.class);
    }

    /**
     * Updates the rule condition action.
     *
     * @param updateVO Data object containing the rule conditions to update.
     * @return Returns the result of the updated rule condition action.
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public RuleConditionResultVO updateRuleConditionAction(RuleConditionUpdateVO updateVO) {

        // Fetch and validate the RuleCondition to be updated
        RuleCondition existingCondition = Optional.ofNullable(superManager.getById(updateVO.getId()))
                .orElseThrow(() -> new BizException("RuleCondition with given identification not found"));

        // Update the RuleCondition
        RuleCondition updatedRuleCondition = updateRuleCondition(updateVO);

        // Process RuleConditionActions
        Optional.ofNullable(updateVO.getConditionActionUpdateVOS())
                .filter(actionUpdateVOS -> !actionUpdateVOS.isEmpty())
                .ifPresent(actionUpdateVOS -> processRuleConditionActions(updatedRuleCondition.getId(), actionUpdateVOS));

        return BeanPlusUtil.toBeanIgnoreError(updatedRuleCondition, RuleConditionResultVO.class);
    }

    /**
     * Retrieves a list of rule conditions based on the provided query criteria.
     *
     * @param query The query conditions encapsulated in {@link RuleConditionPageQuery}.
     * @return A list of {@link RuleConditionResultVO} entities that match the provided query.
     */
    @Override
    public List<RuleConditionResultVO> getRuleConditionList(RuleConditionPageQuery query) {
        List<RuleCondition> ruleConditions = superManager.getRuleConditionList(query);
        return BeanPlusUtil.toBeanList(ruleConditions, RuleConditionResultVO.class);
    }

    /**
     * Processes RuleCondition actions, including creation, update, and deletion.
     *
     * @param ruleConditionId ID of the rule condition to which the actions are associated.
     * @param actionUpdateVOS List of actions to be updated.
     */
    public void processRuleConditionActions(Long ruleConditionId, List<RuleConditionActionUpdateVO> actionUpdateVOS) {
        log.info("Processing RuleCondition actions for ruleConditionId:{} with actions:{}", ruleConditionId, actionUpdateVOS);

        RuleConditionActionPageQuery ruleConditionActionPageQuery = new RuleConditionActionPageQuery();
        ruleConditionActionPageQuery.setRuleConditionId(ruleConditionId);
        List<RuleConditionActionResultVO> existingActions = ruleConditionActionService.getRuleConditionActionList(ruleConditionActionPageQuery);

        // Update or create new actions based on the provided action updates
        actionUpdateVOS.forEach(actionUpdateVO -> {
            Optional<RuleConditionActionResultVO> optionalExistingAction = existingActions.stream()
                    .filter(action -> Objects.equals(action.getId(), actionUpdateVO.getId()))
                    .findFirst();

            if (optionalExistingAction.isPresent()) {
                ruleConditionActionService.updateRuleConditionAction(actionUpdateVO);
            } else {
                RuleConditionActionSaveVO saveVO = BeanPlusUtil.toBeanIgnoreError(actionUpdateVO, RuleConditionActionSaveVO.class);
                saveVO.setRuleConditionId(ruleConditionId);
                ruleConditionActionService.saveRuleConditionAction(saveVO);
            }
        });

        // Delete any existing actions that weren't included in the action updates
        existingActions.stream()
                .filter(existingAction -> actionUpdateVOS.stream().noneMatch(vo -> Objects.equals(vo.getId(), existingAction.getId())))
                .forEach(action -> ruleConditionActionService.deleteRuleConditionAction(action.getId()));
    }


    /**
     * 新增 校验参数
     *
     * @param saveVO
     */
    private void checkedRuleConditionSaveVO(RuleConditionSaveVO saveVO) {

        ArgumentAssert.notNull(saveVO.getRuleId(), "RuleId Cannot be null");
        //规则信息状态
        ArgumentAssert.notNull(saveVO.getStatus(), "Status Cannot be null");
        if (!RuleStatusEnum.STATE_COLLECTION.contains(saveVO.getStatus())) {
            throw BizException.wrap("Status is not exist");
        }
        checkedConditionTypeSupported(saveVO.getConditionType());

        List<DevicePropertiesConditionGroupDTO> devicePropertiesConditionGroupDTOS = parseConditionValue(saveVO.getConditionScheme());
        checkedGroupDurationSeconds(devicePropertiesConditionGroupDTOS);
        checkedAgainstThingModel(saveVO.getConditionType(), devicePropertiesConditionGroupDTOS);
        List<ConditionInfoDTO> conditionInfoDTOList = BeanPlusUtil.copyToList(devicePropertiesConditionGroupDTOS, ConditionInfoDTO.class);
        if (!conditionInfoDTOList.isEmpty()) {
            ArgumentAssert.isTrue(conditionService.check(conditionInfoDTOList));

        }
    }

    /**
     * 按物模型校验左值与阈值 —— 只对设备属性触发有意义，其它类型的 scheme 结构不同。
     *
     * @param conditionType 条件类型
     * @param groups        条件组
     */
    private void checkedAgainstThingModel(Integer conditionType, List<DevicePropertiesConditionGroupDTO> groups) {
        if (!Objects.equals(conditionType, ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue())) {
            return;
        }
        thingModelValidator.validate(groups);
    }

    /**
     * 条件类型必须有对应的执行策略。
     *
     * <p>枚举里列了但没实现的类型(如自定义 API 触发)放行后运行期只会被跳过,在保存入口拒掉。
     *
     * @param conditionType 条件类型取值
     */
    private void checkedConditionTypeSupported(Integer conditionType) {
        ArgumentAssert.notNull(conditionType, "ConditionType Cannot be null");
        if (!ConditionTypeEnum.SUPPORTED_COLLECTION.contains(conditionType)) {
            throw BizException.wrap("ConditionType is not supported yet: " + conditionType);
        }
    }

    /**
     * 新增 构建参数
     *
     * @param saveVO
     * @return
     */
    private RuleCondition builderRuleConditionSaveVO(RuleConditionSaveVO saveVO) {
        RuleCondition ruleCondition = BeanPlusUtil.toBeanIgnoreError(saveVO, RuleCondition.class);
        ruleCondition.setConditionIdentification(String.valueOf(SnowflakeIdUtil.nextId()));
        ruleCondition.setCreatedOrgId(ContextUtil.getCurrentDeptId());
        return ruleCondition;
    }

    /**
     * 修改 校验参数
     *
     * @param updateVO
     */
    private void checkedRuleConditionUpdateVO(RuleConditionUpdateVO updateVO) {
        ArgumentAssert.notNull(updateVO.getId(), "id Cannot be null");
        //规则信息状态
        ArgumentAssert.notNull(updateVO.getStatus(), "Status Cannot be null");
        if (!RuleStatusEnum.STATE_COLLECTION.contains(updateVO.getStatus())) {
            throw BizException.wrap("Status is not exist");
        }
        checkedConditionTypeSupported(updateVO.getConditionType());

        List<DevicePropertiesConditionGroupDTO> devicePropertiesConditionGroupDTOS = parseConditionValue(updateVO.getConditionScheme());
        checkedGroupDurationSeconds(devicePropertiesConditionGroupDTOS);
        checkedAgainstThingModel(updateVO.getConditionType(), devicePropertiesConditionGroupDTOS);
        List<ConditionInfoDTO> conditionInfoDTOList = BeanPlusUtil.copyToList(devicePropertiesConditionGroupDTOS, ConditionInfoDTO.class);
        if (!conditionInfoDTOList.isEmpty()) {
            ArgumentAssert.isTrue(conditionService.check(conditionInfoDTOList));
        }
    }

    /**
     * 条件组的持续时长必须配 uuid，否则运行期没法给它记「连续成立起始时刻」。
     *
     * <p>uuid 由前端生成，配了持续时长之后它同时是运行期计时状态的 key，
     * 缺失会让多个组共用同一份计时。
     *
     * @param groups 条件组
     */
    private void checkedGroupDurationSeconds(List<DevicePropertiesConditionGroupDTO> groups) {
        if (groups == null) {
            return;
        }
        groups.stream()
                .filter(group -> group.getDurationSeconds() != null && group.getDurationSeconds() > 0)
                .forEach(group -> ArgumentAssert.notBlank(group.getUuid(),
                        "Condition group with durationSeconds must have a uuid"));
    }

    /**
     * Parses the condition scheme string into a  st of DevicePropertiesConditionGroupDTO objects.
     *
     * @param conditionValue the condition scheme string to parse
     * @return a list of DevicePropertiesConditionGroupDTO objects
     * @throws RuntimeException if there is an error parsing the condition scheme
     */
    private List<DevicePropertiesConditionGroupDTO> parseConditionValue(String conditionValue) {
        try {
            return objectMapper.readValue(conditionValue, new TypeReference<>() {
            });
        } catch (JacksonException e) {
            log.error("Error parsing the condition scheme string", e);
            throw BizException.wrap("Error parsing the condition scheme string");
        }
    }

    @Override
    public List<RuleConditionWithRuleDTO> findConditionsByScope(String productIdentification,
                                                                String deviceIdentification,
                                                                String ruleIdentification,
                                                                int limit) {
        RuleConditionPageQuery query = new RuleConditionPageQuery();
        if (StrUtil.isNotBlank(ruleIdentification)) {
            Rule rule = ruleManager.findOneByRuleIdentification(ruleIdentification);
            if (rule == null) {
                throw BizException.wrap("未找到规则 " + ruleIdentification);
            }
            query.setRuleId(rule.getId());
        }
        // 把标识下推成 LIKE 粗筛，避免把整张表拉回来；LIKE 会误命中标识出现在任意字段里的行
        // （比如被写进了某个 desc），所以下面必须再精确校验一次。
        //
        // 粗筛只在「凡是命中的行必然包含该字面量」时才成立。设备维度当前是精确匹配
        // （作用于全部设备的 "all" 型条件不展开），所以下推设备标识是安全的；
        // 哪天要支持按设备命中 "all" 型条件，这里必须只下推产品标识，
        // 否则那批条件会在 DB 层就被滤掉、精校根本没机会跑。
        String coarse = StrUtil.isNotBlank(productIdentification) ? productIdentification : deviceIdentification;
        if (StrUtil.isNotBlank(coarse)) {
            query.setConditionScheme(coarse);
        }

        List<RuleCondition> matched = superManager.getRuleConditionList(query).stream()
                .filter(Objects::nonNull)
                .filter(condition -> RuleConditionSchemeParser.matchesScope(
                        condition, productIdentification, deviceIdentification))
                // 多取一条，让调用方能判断是否还有更多，而不是拿满额当「刚好这么多」
                .limit(limit + 1L)
                .toList();
        if (matched.isEmpty()) {
            return List.of();
        }

        // 批量取规则，避免逐条回表；规则被删而条件残留时 map 里取不到，如实带空
        Map<Long, Rule> rules = ruleManager.listByIds(matched.stream()
                        .map(RuleCondition::getRuleId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList()).stream()
                .collect(Collectors.toMap(Rule::getId, rule -> rule, (first, second) -> first));

        return matched.stream()
                .map(condition -> new RuleConditionWithRuleDTO(condition, rules.get(condition.getRuleId())))
                .toList();
    }

}


