package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolOutputSchema;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceShadowResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.TimeseriesResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccessAuditResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyApplicationsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyLoginHistoryResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyOperationsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyPermissionsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyTenantResultVO;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生成的 {@code outputSchema} 必须能校验通过真实返回值。
 *
 * <p>SDK 对声明了 {@code outputSchema} 的工具会强制校验 {@code structuredContent}，
 * 校验不过就把整次调用判成 error。所以 schema 与 VO 之间任何漂移都是运行期故障，
 * 必须在构建期挡住——尤其是字段为 null 这一类，只有恰好取到空值的那次调用才会炸。
 *
 * <p><b>被测的 {@link ToolOutputSchema} 在能力层，本用例却留在 MCP 模块</b>：
 * 校验器 {@code JsonSchemaValidator} 由 SDK 提供，而它正是这份 schema 的真实消费者。
 * 拿别的校验器测等于测了一个没人用的实现。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class ToolOutputSchemaTest {

    private final McpJsonMapper jsonMapper = new McpServerConfiguration().mcpJsonMapper(new ToolCatalog(List.of()));
    private final JsonSchemaValidator validator = McpJsonDefaults.getSchemaValidator();

    @SuppressWarnings("unchecked")
    private void assertValid(Class<?> voType, Object sample) throws Exception {
        Map<String, Object> schema = ToolOutputSchema.of(voType);
        // 走一遍序列化再读回，让校验器看到的形状与线上报文完全一致
        Object structured = jsonMapper.readValue(jsonMapper.writeValueAsString(sample), Map.class);

        JsonSchemaValidator.ValidationResponse response = validator.validate(schema, structured);

        assertTrue(response.valid(),
                () -> voType.getSimpleName() + " 的 outputSchema 与实际返回不符：" + response.errorMessage());
    }

    @Test
    void 字段齐全时校验通过() throws Exception {
        assertValid(MyLoginHistoryResultVO.class, MyLoginHistoryResultVO.builder()
                .since(LocalDateTime.now()).total(72L).truncated(true)
                .records(List.of(MyLoginHistoryResultVO.Item.builder()
                        .loginDate("2026-08-16").createdTime(LocalDateTime.now())
                        .requestIp("127.0.0.1").location("浙江省杭州市")
                        .browser("Chrome").browserVersion("151.0.0.0")
                        .operatingSystem("OSX").status("登录成功").description("登录成功")
                        .build()))
                .build());
    }

    /**
     * 最容易炸的一类：字段为 null。只声明具体类型而不允许 null 时，
     * 平时都正常，恰好取到空值的那次调用才报错。
     */
    @Test
    void 字段大面积为空时同样校验通过() throws Exception {
        assertValid(MyLoginHistoryResultVO.class, MyLoginHistoryResultVO.builder().build());
        assertValid(MyTenantResultVO.class, MyTenantResultVO.builder().build());
        assertValid(MyPermissionsResultVO.class, MyPermissionsResultVO.builder().build());
        assertValid(MyOperationsResultVO.class, MyOperationsResultVO.builder().build());
        assertValid(MyAccessAuditResultVO.class, MyAccessAuditResultVO.builder().build());
        assertValid(MyApplicationsResultVO.class, MyApplicationsResultVO.builder().build());
    }

    @Test
    void 空清单与空元素都校验通过() throws Exception {
        assertValid(MyOperationsResultVO.class, MyOperationsResultVO.builder()
                .since(LocalDateTime.now()).total(0L).truncated(false).records(List.of())
                .build());
        assertValid(MyApplicationsResultVO.class, MyApplicationsResultVO.builder()
                .total(1).truncated(false)
                .applications(List.of(MyApplicationsResultVO.Item.builder().build()))
                .build());
    }

    /**
     * 设备上报值声明为 {@code Object}，实际装的是数字、字符串或布尔。
     * 一旦按「对象」生成 schema，只有恰好取到数值的那次调用才会被判成 error，
     * 而设备属性绝大多数是数值——等于工具基本不可用。
     */
    @Test
    void 设备上报值取到数字时校验通过() throws Exception {
        assertValid(DeviceShadowResultVO.class, DeviceShadowResultVO.builder()
                .deviceIdentification("7939700746264577")
                .services(List.of(DeviceShadowResultVO.Service.builder()
                        .serviceCode("Environment")
                        .properties(List.of(
                                DeviceShadowResultVO.Property.builder()
                                        .propertyCode("temperature").propertyValue(23.5).build(),
                                DeviceShadowResultVO.Property.builder()
                                        .propertyCode("status").propertyValue("RUNNING").build(),
                                DeviceShadowResultVO.Property.builder()
                                        .propertyCode("valveOpen").propertyValue(true).build(),
                                DeviceShadowResultVO.Property.builder()
                                        .propertyCode("never").propertyValue(null).build()))
                        .build()))
                .build());
    }

    @Test
    void 时序聚合值取到数字与字符串时校验通过() throws Exception {
        assertValid(TimeseriesResultVO.class, TimeseriesResultVO.builder()
                .deviceIdentification("7939700746264577")
                .interval("5m").pointCount(2).downsampled(true).truncated(false)
                .properties(List.of(TimeseriesResultVO.Property.builder()
                        .propertyCode("temperature").numeric(true).build()))
                .points(List.of(
                        TimeseriesResultVO.Point.builder()
                                .ts(LocalDateTime.now()).sampleCount(300)
                                .metrics(Map.of("temperature", TimeseriesResultVO.Metric.builder()
                                        .avg(23.5).min(21).max(88.125).last(24).build()))
                                .build(),
                        TimeseriesResultVO.Point.builder()
                                .ts(LocalDateTime.now()).sampleCount(1)
                                .metrics(Map.of("status", TimeseriesResultVO.Metric.builder()
                                        .last("RUNNING").build()))
                                .build()))
                .build());
    }

    /**
     * 证明上面那些「校验通过」不是因为校验器根本不干活。
     */
    @Test
    void 故意写错的schema会被校验拦下() throws Exception {
        Map<String, Object> wrongSchema = Map.of(
                "type", "object",
                "properties", Map.of("total", Map.of("type", "string")));
        Object structured = jsonMapper.readValue(
                jsonMapper.writeValueAsString(MyLoginHistoryResultVO.builder().total(72L).build()), Map.class);

        JsonSchemaValidator.ValidationResponse response = validator.validate(wrongSchema, structured);

        assertEquals(false, response.valid(),
                "把 integer 声明成 string 都能通过，说明校验器没生效，上面的用例全是摆设");
    }

    @Test
    void 嵌套清单的元素结构被展开而不是留空() {
        Map<String, Object> schema = ToolOutputSchema.of(MyLoginHistoryResultVO.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> records = (Map<String, Object>) properties.get("records");
        @SuppressWarnings("unchecked")
        Map<String, Object> items = (Map<String, Object>) records.get("items");
        @SuppressWarnings("unchecked")
        Map<String, Object> itemProperties = (Map<String, Object>) items.get("properties");

        // 元素结构没展开的话 schema 对模型就没有价值，只剩一个 array
        assertTrue(itemProperties.containsKey("loginDate"), "清单元素的字段没有展开：" + items);
        assertTrue(itemProperties.containsKey("createdTime"));
    }

    @Test
    void 字段说明取自VO上的Schema注解不重复维护() {
        Map<String, Object> schema = ToolOutputSchema.of(MyLoginHistoryResultVO.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> truncated = (Map<String, Object>) properties.get("truncated");

        assertTrue(String.valueOf(truncated.get("description")).contains("截断"),
                "description 应取自 VO 的 @Schema：" + truncated);
    }

    @Test
    void 每个字段都允许为null() {
        Map<String, Object> schema = ToolOutputSchema.of(MyPermissionsResultVO.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        properties.forEach((name, value) -> {
            @SuppressWarnings("unchecked")
            List<String> types = (List<String>) ((Map<String, Object>) value).get("type");
            assertTrue(types.contains("null"), name + " 不允许 null，该字段为空时会让整次调用报错");
        });
        assertEquals(false, properties.isEmpty());
    }

    /**
     * 根节点不带 null，嵌套字段仍要带——两件事在同一个生成器里，改一处很容易顺手把另一处也改了。
     * 嵌套那边一旦丢了 null，VO 里任何一个空字段都会把本来正常的调用变成 error。
     */
    @Test
    void 根节点是字面量object而嵌套字段仍可空() {
        Map<String, Object> schema = ToolOutputSchema.of(MyLoginHistoryResultVO.class);

        assertEquals("object", schema.get("type"),
                "根 type 带上了 null，按规范建模的客户端会拒掉整个 tools/list");

        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> records = (Map<String, Object>) properties.get("records");
        assertEquals(List.of("array", "null"), records.get("type"),
                "嵌套字段丢了 null，VO 里任何一个空字段都会把正常调用变成 error");
        @SuppressWarnings("unchecked")
        Map<String, Object> item = (Map<String, Object>) records.get("items");
        assertEquals(List.of("object", "null"), item.get("type"),
                "嵌套对象丢了 null，清单里出现空元素时会整条报错");
    }
}
