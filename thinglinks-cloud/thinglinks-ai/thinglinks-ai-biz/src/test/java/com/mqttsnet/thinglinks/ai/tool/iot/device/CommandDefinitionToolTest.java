package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.CommandDefinitionResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productcommand.vo.param.ProductCommandParamVO;
import com.mqttsnet.thinglinks.productcommandrequest.vo.param.ProductCommandRequestParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 这个工具最危险的失败方式是<b>跨服务重名时静默取第一个</b>：
 * 返回结构完全正常，参数规格却是另一个服务那条同名命令的，
 * 模型照着它填参数下发，错得看不出来。所以重名必须报错并列出候选。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class CommandDefinitionToolTest {

    private static final String PRODUCT = "2992007290322944";

    private ProductMcpFacade facade;
    private CommandDefinitionTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(ProductMcpFacade.class);
        tool = new CommandDefinitionTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static ProductCommandParamVO command(String code, ProductCommandRequestParamVO... requests) {
        return ProductCommandParamVO.builder()
                .commandCode(code).commandName(code + "命令").description("说明")
                .requests(List.of(requests))
                .build();
    }

    private static ProductCommandRequestParamVO param(String code, String unit) {
        return ProductCommandRequestParamVO.builder()
                .parameterCode(code).parameterName(code + "参数")
                .datatype("int").required("true").min("0").max("100").unit(unit)
                .build();
    }

    private static ProductServiceParamVO service(String code, ProductCommandParamVO... commands) {
        return ProductServiceParamVO.builder()
                .serviceCode(code).serviceName(code + "服务")
                .commands(List.of(commands))
                .build();
    }

    private void modelWith(ProductServiceParamVO... services) {
        when(facade.getThingModel(anyString())).thenReturn(R.success(
                ProductParamVO.builder().productIdentification(PRODUCT).services(List.of(services)).build()));
    }

    @Test
    void 返回参数的完整规格含单位() {
        modelWith(service("ctrl", command("setBrightness", param("brightness", "%"))));

        CommandDefinitionResultVO result = tool.getCommandDefinition(PRODUCT, "setBrightness", null);

        assertEquals("ctrl", result.getServiceCode());
        assertEquals(1, result.getRequests().size());
        CommandDefinitionResultVO.Parameter first = result.getRequests().get(0);
        assertEquals("brightness", first.getParameterCode());
        assertEquals("%", first.getUnit(), "单位丢了，量纲对不上是下发被拒的常见原因");
        assertEquals("true", first.getRequired());
        assertEquals("100", first.getMax());
    }

    /** 本类的由来：静默取第一个会返回另一个服务的参数规格，且看不出错 */
    @Test
    void 跨服务重名时报错并列出候选服务() {
        modelWith(service("ctrl", command("reset", param("a", null))),
                service("display", command("reset", param("b", null))));

        BizException e = assertThrows(BizException.class,
                () -> tool.getCommandDefinition(PRODUCT, "reset", null));

        assertTrue(e.getMessage().contains("ctrl") && e.getMessage().contains("display"),
                () -> "没列出候选服务，调用方不知道该传哪个，实际：" + e.getMessage());
        assertTrue(e.getMessage().contains("serviceCode"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 重名时给了服务编码就能定位() {
        modelWith(service("ctrl", command("reset", param("a", "秒"))),
                service("display", command("reset", param("b", "次"))));

        CommandDefinitionResultVO result = tool.getCommandDefinition(PRODUCT, "reset", "display");

        assertEquals("display", result.getServiceCode());
        assertEquals("b", result.getRequests().get(0).getParameterCode());
    }

    @Test
    void 命令不存在时指向物模型工具() {
        modelWith(service("ctrl", command("setVolume", param("volume", null))));

        BizException e = assertThrows(BizException.class,
                () -> tool.getCommandDefinition(PRODUCT, "setVolumeX", null));

        assertTrue(e.getMessage().contains("get_thing_model"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 服务编码写错时列出可选服务并要求确认() {
        modelWith(service("ctrl", command("reset")), service("display", command("reset")));

        BizException e = assertThrows(BizException.class,
                () -> tool.getCommandDefinition(PRODUCT, "reset", "ctrlX"));

        assertTrue(e.getMessage().contains("ctrl(ctrl服务)"), () -> "实际：" + e.getMessage());
        assertTrue(e.getMessage().contains("向用户确认"), () -> "实际：" + e.getMessage());
    }

    /** 不带参数的命令是合法的，要返回空清单而不是报错 */
    @Test
    void 无参命令返回空清单而不是报错() {
        modelWith(service("ctrl", command("reboot")));

        CommandDefinitionResultVO result = tool.getCommandDefinition(PRODUCT, "reboot", null);

        assertTrue(result.getRequests().isEmpty());
        assertTrue(result.getResponses().isEmpty());
    }

    @Test
    void 命令编码为空时本地拦下并指向物模型工具() {
        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.getCommandDefinition(PRODUCT, "", null));

        assertTrue(e.getMessage().contains("get_thing_model"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 下游超时报成可重试() {
        when(facade.getThingModel(anyString())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.getCommandDefinition(PRODUCT, "reboot", null));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }
}
