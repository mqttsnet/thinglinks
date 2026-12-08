package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.ThingModelResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 物模型是阈值复核的判据来源——单位与量程从这里来,规则条件里的阈值要跟它比。
 * 所以这里最要紧的是<b>数量统计不能被截断影响</b>:
 * 服务列表可以只给前 50 个,但 serviceCount / propertyCount 说的是「这个产品有多少」,
 * 跟着截断就成了错误事实,而模型会拿它去回答「这个产品定义了几个属性」。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class ThingModelToolTest {

    private static final String PRODUCT = "2992007290322944";

    private ProductMcpFacade facade;
    private ThingModelTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(ProductMcpFacade.class);
        tool = new ThingModelTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static ProductServiceParamVO service(String code, int propertyCount) {
        return ProductServiceParamVO.builder()
                .serviceCode(code).serviceName(code + "服务")
                .properties(IntStream.range(0, propertyCount)
                        .mapToObj(index -> ProductPropertyParamVO.builder()
                                .propertyCode(code + "_p" + index).unit("℃").build())
                        .toList())
                .build();
    }

    private void modelWith(List<ProductServiceParamVO> services) {
        when(facade.getThingModel(anyString())).thenReturn(R.success(ProductParamVO.builder()
                .productIdentification(PRODUCT).productName("温控器")
                .activeVersionNo("1900512345678901")
                .services(services).build()));
    }

    /** 本类的由来：截断的是清单，不是统计 */
    @Test
    void 服务清单截断但数量统计保持真实() {
        modelWith(IntStream.range(0, 60).mapToObj(i -> service("s" + i, 2)).toList());

        ThingModelResultVO result = tool.getThingModel(PRODUCT);

        assertEquals(50, result.getServices().size(), "清单该按上限截断");
        assertEquals(60, result.getServiceCount(), "服务总数跟着截断，「这个产品有几个服务」就答错了");
        assertEquals(120, result.getPropertyCount(),
                "属性总数只统计了前 50 个服务的话，阈值复核会以为有些属性不存在");
        assertTrue(result.getTruncated());
    }

    @Test
    void 未截断时不置位() {
        modelWith(List.of(service("env", 3), service("power", 2)));

        ThingModelResultVO result = tool.getThingModel(PRODUCT);

        assertEquals(2, result.getServiceCount());
        assertEquals(5, result.getPropertyCount());
        assertFalse(result.getTruncated());
    }

    /** 没有服务的产品是合法的（刚建还没配物模型），要返回空而不是报错 */
    @Test
    void 没有服务的产品返回零而不是报错() {
        modelWith(List.of());

        ThingModelResultVO result = tool.getThingModel(PRODUCT);

        assertEquals(0, result.getServiceCount());
        assertEquals(0, result.getPropertyCount());
        assertFalse(result.getTruncated());
    }

    @Test
    void 服务没有属性时不计入属性总数() {
        modelWith(List.of(service("env", 0), service("power", 4)));

        assertEquals(4, tool.getThingModel(PRODUCT).getPropertyCount());
    }

    @Test
    void 查不到产品时不透露标识是否被占用() {
        when(facade.getThingModel(anyString())).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class, () -> tool.getThingModel(PRODUCT));

        assertTrue(e.getMessage().contains("请确认产品标识是否正确"), () -> "实际：" + e.getMessage());
        assertFalse(e.getMessage().contains("租户"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 产品标识为空时本地拦下() {
        assertThrows(ArgumentException.class, () -> tool.getThingModel(""));
        verify(facade, never()).getThingModel(anyString());
    }

    @Test
    void 下游超时报成可重试而不是查无此产品() {
        when(facade.getThingModel(anyString())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.getThingModel(PRODUCT));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
        assertFalse(e.getMessage().contains("未找到"), () -> "实际：" + e.getMessage());
    }
}
