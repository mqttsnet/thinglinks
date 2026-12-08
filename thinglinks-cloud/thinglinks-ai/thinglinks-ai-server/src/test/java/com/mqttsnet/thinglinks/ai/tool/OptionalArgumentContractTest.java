package com.mqttsnet.thinglinks.ai.tool;

import com.mqttsnet.thinglinks.base.api.BaseOperationLogInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.DeviceOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.mcp.DeviceMcpApi;
import com.mqttsnet.thinglinks.msg.api.MsgApi;
import com.mqttsnet.thinglinks.link.api.inner.OtaOpenInnerApi;
import com.mqttsnet.thinglinks.rule.api.RuleOpenInnerApi;
import com.mqttsnet.thinglinks.rule.api.mcp.RuleMcpApi;
import com.mqttsnet.thinglinks.system.api.DefLoginLogInnerApi;
import com.mqttsnet.thinglinks.view.api.ViewProjectMcpApi;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具 schema 里声明可省略的入参，链路上每一层都必须真的允许省略。
 *
 * <p>典型错误：{@code inputSchema} 写着 {@code required: []}，但 HTTP Interface 的
 * {@code @RequestParam} 默认必填，模型不传参数时抛 {@code Missing request parameter value}。
 * 单测 mock 掉 Facade 会跨过这一层，只有运行时才暴露，所以在这里按反射钉住。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class OptionalArgumentContractTest {

    @Test
    void 登录记录的可选入参在HTTP接口上也可省略() {
        assertOptional(DefLoginLogInnerApi.class, "findSelfHistory", List.of("days", "limit"));
    }

    @Test
    void 操作记录的可选入参在HTTP接口上也可省略() {
        assertOptional(BaseOperationLogInnerApi.class, "findSelfHistory", List.of("days", "limit"));
    }

    /**
     * query_timeseries 只把 deviceIdentification / startTime / endTime 列进 required，
     * 其余四个在 HTTP 层也必须真的可省——尤其 serviceCode，产品只有一个服务时模型通常不会传。
     */
    @Test
    void 时序查询的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "queryTimeseries",
                List.of("serviceCode", "propertyCodes", "maxPoints", "raw"));
    }

    @Test
    void 区间统计的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "queryMetricStats",
                List.of("serviceCode", "propertyCodes"));
    }

    @Test
    void 横向对比的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "compareDevices", List.of("serviceCode"));
    }

    @Test
    void 设备影子的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "getDeviceShadowSnapshot",
                List.of("serviceCode", "startTime", "endTime"));
    }

    @Test
    void 设备命令历史的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "listDeviceCommands", List.of("status", "limit"));
    }

    /**
     * list_ota_upgrade_tasks 的 required 是空的——三个入参在 HTTP 层必须全都能省，
     * 「有几个升级任务」这种问法模型一个参数都不会传。
     */
    @Test
    void OTA任务清单的可选入参在HTTP接口上也可省略() {
        assertOptional(OtaOpenInnerApi.class, "listUpgradeTasksByNorthbound",
                List.of("productIdentification", "taskStatus", "limit"));
    }

    /**
     * taskId 与 deviceIdentification 是「至少给一个」而不是「都必填」，
     * 所以两者在 HTTP 层都得可省，由服务端做二选一校验。
     */
    @Test
    void OTA升级记录的可选入参在HTTP接口上也可省略() {
        assertOptional(OtaOpenInnerApi.class, "listUpgradeRecordsByNorthbound",
                List.of("taskId", "deviceIdentification", "upgradeStatus", "limit"));
    }

    /**
     * get_data_bridge_traces 的六个入参全可选：不传就是「最近的转发记录」，
     * 这也是「数据为什么没进我的库」最自然的第一问。
     */
    @Test
    void 数据桥接追踪的可选入参在HTTP接口上也可省略() {
        assertOptional(RuleOpenInnerApi.class, "listBridgeTracesByNorthbound",
                List.of("traceId", "deviceIdentification", "status", "startTime", "endTime", "limit"));
    }

    /**
     * 站内信只有 recipientId 是必填（由服务端注入本人），其余三个必须可省——
     * 「我有什么未读消息」这种问法模型只会传 isRead。
     */
    /**
     * get_operation_audit 五个入参全可选：不传就是「最近有谁动过什么」，
     * 这也是事故复盘最自然的第一问。
     */
    @Test
    void 操作审计的可选入参在HTTP接口上也可省略() {
        assertOptional(BaseOperationLogInnerApi.class, "findAuditHistory",
                List.of("operator", "description", "type", "days", "limit"));
    }

    @Test
    void 站内信的可选入参在HTTP接口上也可省略() {
        assertOptional(MsgApi.class, "listNoticesByNorthbound", List.of("isRead", "isHandle", "limit"));
    }

    /**
     * list_devices 的 required 是空的，四个入参在 HTTP 层必须全都能省——
     * 「有哪些设备」这种问法模型一个参数都不会传。
     */
    @Test
    void 设备清单的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "listDevices",
                List.of("productIdentification", "groupId", "connectStatus", "limit"));
    }

    /**
     * list_device_locations 的 required 是空的——五个入参在 HTTP 层必须全都能省。
     * 服务端只校验「设备标识与行政区划至少给一个」，不能由 HTTP 层提前拦掉。
     */
    @Test
    void 设备位置的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceMcpApi.class, "listDeviceLocations",
                List.of("deviceIdentifications", "provinceCode", "cityCode", "regionCode", "limit"));
    }

    /**
     * list_rules 的 required 是空的。「有哪些规则」「哪些规则停用了」这种问法
     * 模型一个参数都不会传，HTTP 层提前拦掉的话，排查链路的第一步就断了。
     */
    @Test
    void 规则清单的可选入参在HTTP接口上也可省略() {
        assertOptional(RuleMcpApi.class, "listRules",
                List.of("ruleIdentification", "ruleName", "status", "limit"));
    }

    @Test
    void 规则条件的可选入参在HTTP接口上也可省略() {
        assertOptional(RuleMcpApi.class, "listRuleConditions",
                List.of("productIdentification", "deviceIdentification", "ruleIdentification", "limit"));
    }

    @Test
    void 告警记录的可选入参在HTTP接口上也可省略() {
        assertOptional(RuleMcpApi.class, "listAlarmRecords",
                List.of("alarmIdentification", "handledStatus", "days", "limit"));
    }

    /**
     * get_rule_trigger_stats 的 required 是空的，工具描述还写明「ruleIdentification 省略即统计
     * 当前企业全部规则」。若 HTTP 层按必填处理，模型问「最近规则跑了多少次」不带规则标识，
     * 请求根本没发出去就抛 Missing request parameter value。
     */
    @Test
    void 规则触发统计的可选入参在HTTP接口上也可省略() {
        assertOptional(RuleMcpApi.class, "getRuleTriggerStats", List.of("ruleIdentification", "days"));
    }

    @Test
    void 大屏清单的可选入参在HTTP接口上也可省略() {
        assertOptional(ViewProjectMcpApi.class, "listProjects",
                List.of("projectName", "status", "limit"));
    }

    @Test
    void 设备分组清单的可选入参在HTTP接口上也可省略() {
        assertOptional(DeviceOpenInnerApi.class, "listDeviceGroupsByNorthbound",
                List.of("type", "state", "limit"));
    }

    @Test
    void OTA升级包清单的可选入参在HTTP接口上也可省略() {
        assertOptional(OtaOpenInnerApi.class, "listUpgradePackagesByNorthbound",
                List.of("productIdentification", "packageType", "limit"));
    }

    /**
     * {@code name} 与 {@code value} 是 {@code @AliasFor} 互为别名，Spring 视为等价，
     * 但反射读到的是<b>实际写下的那个</b>属性，另一个是空串。
     * 只认其中一种的话，换种写法这条用例就会空转——两种都收。
     */
    private static String parameterName(RequestParam requestParam) {
        return requestParam.name().isEmpty() ? requestParam.value() : requestParam.name();
    }

    private static void assertOptional(Class<?> api, String methodName, List<String> optionalArguments) {
        Method method = java.util.Arrays.stream(api.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new AssertionError(api.getSimpleName() + " 没有方法 " + methodName));

        boolean checkedAny = false;
        for (Parameter parameter : method.getParameters()) {
            RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
            if (requestParam == null) {
                continue;
            }
            String declaredName = parameterName(requestParam);
            if (!optionalArguments.contains(declaredName)) {
                continue;
            }
            checkedAny = true;
            assertFalse(requestParam.required(),
                    () -> api.getSimpleName() + "." + methodName + " 的 " + declaredName
                            + " 标成了必填，模型按 inputSchema 省略该参数时会报 Missing request parameter value");
        }
        // 参数改名后上面的循环会空转，这条保证用例不会无声地永远通过
        assertTrue(checkedAny,
                () -> api.getSimpleName() + "." + methodName + " 上没找到任何可选入参，"
                        + "期望的可选入参名 " + optionalArguments + " 可能与实际参数名脱节");
    }
}
