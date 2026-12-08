/**
 * 规则条件、告警记录与触发统计。
 *
 * <p>已实现 {@code list_rule_conditions}、{@code get_alarm_records}；
 * 规划中还有 {@code get_rule_trigger_stats}。rule 侧原本零只读接口，两者所需的
 * {@code /inner/mcp/rule} 端点已建好，后续工具可直接沿用这套骨架。
 *
 * <p>注意与 {@code /inner/ruleOpen} 区分：那组是规则引擎自身的运维与调度入口
 * （脚本执行、插件安装、桥接巡检），不是 MCP 面。
 *
 * <p>{@code RuleOpenInnerFacade} 的 {@code executeScript} / {@code executeScriptContent}
 * 是 Groovy 脚本执行，禁止包装。
 *
 * <p>{@code conditionType = DEVICE_PROPERTIES_TRIGGER} 时 {@code RuleCondition.conditionScheme}
 * 为强类型 JSON，其 {@code leftParam} 含 productIdentification / deviceIdentification /
 * serviceCode / field，可定位到物模型属性；{@code rightParams[].value} 是阈值。
 * 其余 conditionType 结构完全不同，一律不解析、置 {@code parsed=false} 并保留原文——
 * 硬解出一个半对的结构比明说「没解析」危险得多。解析口径集中在
 * {@code RuleConditionSchemeParser}，过滤与出参转换共用，避免两处漂移。
 *
 * <p><b>{@code RuleAlarmRecord} 没有结构化设备字段</b>，也没有指回规则条件的外键。
 * 设备身份只可能出现在 {@code contentData}——那是用户自定义模板渲染出的 Markdown 自由文本，
 * 写没写 {@code ${device.identification}} 全看模板作者。<b>不得从告警文案解析设备</b>：
 * 依赖当前模板的措辞与标点，改一次模板就静默失效，且失效方式是解析出一个错的设备。
 * 工具层显式返回 {@code deviceIdentityStructured=false}，让模型知道该反问而不是该推断。
 *
 * <p><b>按设备筛条件是精确匹配</b>：平台用字面量 {@code "all"}（{@code BizConstant.ALL}）表示
 * 「该产品下全部设备」，这类条件当前刻意不展开，按设备筛不返回。带来的口径必须在工具描述与返回值
 * 字段说明里写清：按设备筛出 0 条只说明「没有专门为这台设备配的条件」，不等于「没有规则在盯它」，
 * 要看全得改按产品查。
 *
 * <p>相应地，DB 侧的 {@code conditionScheme LIKE} 粗筛<b>当前</b>可以下推设备标识——
 * 该前提正是「all 型条件不参与设备筛」。哪天改为展开 all，就必须同时停止下推设备标识，
 * 否则那批条件在 DB 层就被滤掉、精校根本没机会跑，表现为假阴性。
 * {@code RuleConditionScopeQueryTest} 把这两条绑在一起钉住。
 *
 * <p>阈值对错单看阈值判断不了，必须与物模型的单位、量程并排看——
 * 这是规则误报最常见的成因。比对结果只给事实（类型不一致、阈值越量程），不下结论：
 * 越量程也可能是故意的，有人用不可能的读数表达「出现异常值时告警」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
package com.mqttsnet.thinglinks.ai.tool.iot.rule;
