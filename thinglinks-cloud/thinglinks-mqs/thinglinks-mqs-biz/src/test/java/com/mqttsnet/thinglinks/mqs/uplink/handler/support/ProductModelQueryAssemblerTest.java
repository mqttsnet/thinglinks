package com.mqttsnet.thinglinks.mqs.uplink.handler.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.protocol.enumeration.ProductModelQueryStatusEnum;
import com.mqttsnet.thinglinks.protocol.vo.param.ProductModelQueryParam;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelQueryResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("物模型查询响应装配器")
class ProductModelQueryAssemblerTest {

    private static final String PRODUCT = "P1";
    private static final String VERSION = "v1";

    @Test
    @DisplayName("预算充足时一次返回全部服务,hasMore 为 false")
    void returnsAllServicesWhenBudgetIsEnough() {
        ProductModelQueryResultVO result = assembler(1024 * 1024)
            .assemble(null, PRODUCT, VERSION, model(5), false);

        assertThat(result.getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.SUCCESS.getValue());
        assertThat(result.getServiceTotal()).isEqualTo(5);
        assertThat(result.getServiceOffset()).isZero();
        assertThat(result.getHasMore()).isFalse();
        assertThat(result.getModel().getServices()).hasSize(5);
    }

    @Test
    @DisplayName("serviceCodes 只保留指定服务,serviceTotal 按过滤后计")
    void filtersByServiceCodes() {
        ProductModelQueryParam param = ProductModelQueryParam.builder()
            .serviceCodes(List.of("svc-1", "svc-3"))
            .build();

        ProductModelQueryResultVO result = assembler(1024 * 1024)
            .assemble(param, PRODUCT, VERSION, model(5), false);

        assertThat(result.getServiceTotal()).isEqualTo(2);
        assertThat(result.getModel().getServices())
            .extracting(ProductModelResultVO.ServiceItem::getServiceCode)
            .containsExactly("svc-1", "svc-3");
    }

    @Test
    @DisplayName("serviceCodes 一个都没命中时如实返回空服务列表,而不是退化成全量")
    void returnsEmptyWhenNoServiceCodeMatches() {
        ProductModelQueryParam param = ProductModelQueryParam.builder()
            .serviceCodes(List.of("not-exist"))
            .build();

        ProductModelQueryResultVO result = assembler(1024 * 1024)
            .assemble(param, PRODUCT, VERSION, model(5), false);

        assertThat(result.getServiceTotal()).isZero();
        assertThat(result.getModel().getServices()).isEmpty();
        assertThat(result.getHasMore()).isFalse();
    }

    @Test
    @DisplayName("serviceOffset 越界返回参数非法,且不带模型体")
    void rejectsOutOfRangeOffset() {
        ProductModelQueryParam beyond = ProductModelQueryParam.builder().serviceOffset(5).build();
        ProductModelQueryParam negative = ProductModelQueryParam.builder().serviceOffset(-1).build();

        assertThat(assembler(1024 * 1024).assemble(beyond, PRODUCT, VERSION, model(5), false))
            .satisfies(result -> {
                assertThat(result.getStatusCode())
                    .isEqualTo(ProductModelQueryStatusEnum.INVALID_PARAM.getValue());
                assertThat(result.getModel()).isNull();
            });
        assertThat(assembler(1024 * 1024).assemble(negative, PRODUCT, VERSION, model(5), false)
            .getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.INVALID_PARAM.getValue());
    }

    @Test
    @DisplayName("超预算时按服务切片,续拉能不重不漏拼回全部服务")
    void slicesByBudgetAndResumesWithoutGapOrOverlap() {
        ProductModelCacheVO source = model(6);
        ProductModelQueryAssembler assembler = assembler(oneServiceBudget(source, 2));

        List<String> collected = new ArrayList<>();
        int offset = 0;
        boolean hasMore = true;
        int rounds = 0;
        while (hasMore && rounds++ < 10) {
            ProductModelQueryParam param = ProductModelQueryParam.builder().serviceOffset(offset).build();
            ProductModelQueryResultVO result = assembler.assemble(param, PRODUCT, VERSION, model(6), false);

            assertThat(result.getServiceOffset()).isEqualTo(offset);
            List<String> codes = result.getModel().getServices().stream()
                .map(ProductModelResultVO.ServiceItem::getServiceCode).toList();
            assertThat(codes).isNotEmpty();
            collected.addAll(codes);
            offset += codes.size();
            hasMore = result.getHasMore();
        }

        assertThat(hasMore).isFalse();
        assertThat(collected).containsExactly("svc-0", "svc-1", "svc-2", "svc-3", "svc-4", "svc-5");
    }

    @Test
    @DisplayName("同一预算下加密设备切得更早 —— 密文膨胀已折算进预算")
    void shrinksBudgetForEncryptedDevice() {
        ProductModelCacheVO source = model(6);
        int budget = oneServiceBudget(source, 3);

        int plain = assembler(budget).assemble(null, PRODUCT, VERSION, model(6), false)
            .getModel().getServices().size();
        int encrypted = assembler(budget).assemble(null, PRODUCT, VERSION, model(6), true)
            .getModel().getServices().size();

        assertThat(encrypted).isLessThan(plain);
    }

    @Test
    @DisplayName("单个服务就超预算时仍返回一个,避免设备空片死循环")
    void alwaysMakesProgressWhenSingleServiceExceedsBudget() {
        ProductModelQueryResultVO result = assembler(1)
            .assemble(null, PRODUCT, VERSION, model(3), false);

        assertThat(result.getModel().getServices()).hasSize(1);
        assertThat(result.getHasMore()).isTrue();
    }

    private ProductModelQueryAssembler assembler(int payloadMaxBytes) {
        ModelQueryProperties properties = new ModelQueryProperties();
        properties.setPayloadMaxBytes(payloadMaxBytes);
        return new ProductModelQueryAssembler(properties);
    }

    /**
     * 造一个"恰好能装下 count 个服务"的预算:骨架开销 + count 个服务体 + 少量余量。
     */
    private int oneServiceBudget(ProductModelCacheVO source, int count) {
        ProductModelResultVO projected =
            com.mqttsnet.thinglinks.converter.ProductModelProtocolConverter.toProtocolModel(source);
        List<ProductModelResultVO.ServiceItem> services = projected.getServices();
        projected.setServices(List.of());
        int skeleton = com.alibaba.fastjson2.JSON.toJSONString(projected).getBytes().length;
        int perService = com.alibaba.fastjson2.JSON.toJSONString(services.get(0)).getBytes().length;
        return skeleton + perService * count;
    }

    private ProductModelCacheVO model(int serviceCount) {
        List<ProductServiceParamVO> services = IntStream.range(0, serviceCount)
            .mapToObj(i -> ProductServiceParamVO.builder()
                .serviceCode("svc-" + i)
                .serviceName("服务" + i)
                .serviceStatus(0)
                .properties(List.of(ProductPropertyParamVO.builder()
                    .propertyCode("p" + i)
                    .propertyName("属性" + i)
                    .datatype("int")
                    .build()))
                .commands(List.of())
                .build())
            .toList();
        return ProductModelCacheVO.builder()
            .productIdentification(PRODUCT)
            .productName("测试产品")
            .activeVersionNo(VERSION)
            .services(services)
            .build();
    }
}
