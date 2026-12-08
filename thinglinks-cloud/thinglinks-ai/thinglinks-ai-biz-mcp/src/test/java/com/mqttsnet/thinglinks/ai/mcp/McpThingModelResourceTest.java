package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ThingModelTool;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 资源与 {@code get_thing_model} 工具是同一份数据的两个入口,
 * 所以最要紧的是<b>两条路给出的内容必须一致</b> —— 各写一份取数逻辑的话,
 * 它们会慢慢给出不一样的物模型,而这种偏差没有任何报错,
 * 表现是「同一个产品,工具说有 4 个服务、资源说有 3 个」。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class McpThingModelResourceTest {

    private static final String PRODUCT = "2992007290322944";
    private static final String URI = "thinglinks://product/" + PRODUCT + "/thing-model";

    private ProductMcpFacade facade;
    private McpThingModelResource resource;

    @BeforeEach
    void setUp() {
        facade = mock(ProductMcpFacade.class);
        McpServerConfiguration configuration = new McpServerConfiguration();
        resource = new McpThingModelResource(configuration.mcpJsonMapper(new ToolCatalog(List.of())),
                new ThingModelTool(facade));
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private void productWith(int serviceCount) {
        when(facade.getThingModel(anyString())).thenReturn(R.success(ProductParamVO.builder()
                .productIdentification(PRODUCT).productName("温控器")
                .services(java.util.stream.IntStream.range(0, serviceCount)
                        .mapToObj(i -> ProductServiceParamVO.builder()
                                .serviceCode("s" + i)
                                .properties(List.of(ProductPropertyParamVO.builder()
                                        .propertyCode("temperature").unit("℃").build()))
                                .build())
                        .toList())
                .build()));
    }

    @Test
    void 读取返回与工具同源的内容() {
        productWith(2);

        McpSchema.ReadResourceResult result = resource.read(new McpSchema.ReadResourceRequest(URI));

        assertEquals(1, result.contents().size());
        McpSchema.TextResourceContents contents = (McpSchema.TextResourceContents) result.contents().get(0);
        assertEquals(URI, contents.uri());
        assertEquals("application/json", contents.mimeType());
        assertTrue(contents.text().contains("\"serviceCount\":2"),
                () -> "内容与工具不一致，两条路会给出不同的物模型，实际：" + contents.text());
        assertTrue(contents.text().contains("temperature"));
    }

    @Test
    void 从URI里取出产品标识() {
        assertEquals(PRODUCT, McpThingModelResource.extractProductIdentification(URI));
    }

    /**
     * URI 写错时必须明确报错。回空串的话会一路走到下游变成一次「产品不存在」，
     * 排查时完全看不出真正的原因是 URI 格式不对。
     */
    @Test
    void URI格式不对时报格式错而不是产品不存在() {
        for (String bad : new String[]{
                "thinglinks://product/" + PRODUCT,
                "thinglinks://device/" + PRODUCT + "/thing-model",
                "thinglinks://product//thing-model",
                null}) {
            BizException e = assertThrows(BizException.class,
                    () -> McpThingModelResource.extractProductIdentification(bad));
            assertTrue(e.getMessage().contains("URI"),
                    () -> "错误没指向 URI，实际：" + e.getMessage());
        }
    }

    /** 产品查不到时抛业务异常，不能回一个空 JSON——那会被读成「这个产品没配服务」 */
    @Test
    void 产品不存在时抛异常而不是回空内容() {
        when(facade.getThingModel(anyString())).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class,
                () -> resource.read(new McpSchema.ReadResourceRequest(URI)));

        assertTrue(e.getMessage().contains("未找到产品"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 模板声明的URI与解析逻辑一致() {
        McpSchema.ResourceTemplate template = resource.template();

        assertEquals(McpThingModelResource.URI_TEMPLATE, template.uriTemplate());
        assertEquals("application/json", template.mimeType());
        assertTrue(template.description().contains("unit"),
                "描述里没说明单位与量程是判据来源，模型不知道该用它做什么");
    }
}
