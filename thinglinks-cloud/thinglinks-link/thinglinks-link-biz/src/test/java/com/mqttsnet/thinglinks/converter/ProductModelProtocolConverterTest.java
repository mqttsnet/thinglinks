package com.mqttsnet.thinglinks.converter;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.productcommand.vo.param.ProductCommandParamVO;
import com.mqttsnet.thinglinks.productcommandrequest.vo.param.ProductCommandRequestParamVO;
import com.mqttsnet.thinglinks.productcommandresponse.vo.param.ProductCommandResponseParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("物模型出网投影转换器")
class ProductModelProtocolConverterTest {

    @Nested
    @DisplayName("字段覆盖(防投影漂移)")
    class FieldCoverage {

        /**
         * 内部物模型每新增一个字段,都必须显式决策"要不要出网":
         * 出网就补到投影 VO,不出网就登记进这里的内部字段集合。两样都没做时本测试失败,
         * 而不是让新字段随自动拷贝默默流到设备侧。
         */
        @Test
        @DisplayName("投影字段 = 内部字段 - 内部专用字段,新增字段漏同步即失败")
        void projectionCoversEverySourceFieldExceptInternalOnes() {
            assertProjection(ProductModelCacheVO.class, ProductModelResultVO.class,
                Set.of("tenantId", "templateId"));

            assertProjection(ProductServiceParamVO.class, ProductModelResultVO.ServiceItem.class,
                Set.of("productId", "createdOrgId"));

            assertProjection(ProductPropertyParamVO.class,
                ProductModelResultVO.ServiceItem.PropertyItem.class,
                Set.of("serviceId", "createdOrgId"));

            assertProjection(ProductCommandParamVO.class,
                ProductModelResultVO.ServiceItem.CommandItem.class,
                Set.of("serviceId", "createdOrgId"));

            // 请求参数与响应参数去掉内部字段后完全同构,故共用一个投影类型
            assertProjection(ProductCommandRequestParamVO.class,
                ProductModelResultVO.ServiceItem.CommandItem.ParameterItem.class,
                Set.of("serviceId", "commandId", "createdOrgId"));
            assertProjection(ProductCommandResponseParamVO.class,
                ProductModelResultVO.ServiceItem.CommandItem.ParameterItem.class,
                Set.of("serviceId", "commandId", "createdOrgId"));
        }

        @Test
        @DisplayName("租户线列与内部主键一个都不许出现在投影树上")
        void projectionTreeCarriesNoInternalIdentifier() {
            Set<String> banned = Set.of("tenantId", "createdOrgId", "templateId",
                "productId", "serviceId", "commandId");
            List<Class<?>> tree = List.of(
                ProductModelResultVO.class,
                ProductModelResultVO.ServiceItem.class,
                ProductModelResultVO.ServiceItem.PropertyItem.class,
                ProductModelResultVO.ServiceItem.CommandItem.class,
                ProductModelResultVO.ServiceItem.CommandItem.ParameterItem.class);
            tree.forEach(type -> assertThat(fieldNames(type))
                .as("%s 不应携带内部字段", type.getSimpleName())
                .doesNotContainAnyElementsOf(banned));
        }

        private void assertProjection(Class<?> source, Class<?> target, Set<String> internalOnly) {
            Set<String> sourceFields = fieldNames(source);
            assertThat(sourceFields)
                .as("%s 的内部字段登记表已过期,登记了不存在的字段", source.getSimpleName())
                .containsAll(internalOnly);
            Set<String> expected = sourceFields.stream()
                .filter(name -> !internalOnly.contains(name))
                .collect(Collectors.toSet());
            assertThat(fieldNames(target))
                .as("%s 未覆盖 %s 的全部出网字段", target.getSimpleName(), source.getSimpleName())
                .containsExactlyInAnyOrderElementsOf(expected);
        }

        private Set<String> fieldNames(Class<?> type) {
            return Arrays.stream(type.getDeclaredFields())
                .filter(field -> !field.isSynthetic())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .collect(Collectors.toSet());
        }
    }

    @Nested
    @DisplayName("投影映射")
    class Projection {

        @Test
        @DisplayName("整棵树逐层映射,命令请求与响应各自落到参数列表")
        void mapsWholeTree() {
            ProductModelResultVO result = ProductModelProtocolConverter.toProtocolModel(sampleModel());

            assertThat(result.getProductIdentification()).isEqualTo("P1");
            assertThat(result.getActiveVersionNo()).isEqualTo("v1");
            assertThat(result.getServices()).hasSize(1);

            ProductModelResultVO.ServiceItem service = result.getServices().get(0);
            assertThat(service.getServiceCode()).isEqualTo("temperature");
            assertThat(service.getProperties()).singleElement()
                .satisfies(property -> {
                    assertThat(property.getPropertyCode()).isEqualTo("temp");
                    assertThat(property.getUnit()).isEqualTo("C");
                });
            assertThat(service.getCommands()).singleElement()
                .satisfies(command -> {
                    assertThat(command.getCommandCode()).isEqualTo("SET_TEMP");
                    assertThat(command.getRequests()).singleElement()
                        .satisfies(p -> assertThat(p.getParameterCode()).isEqualTo("target"));
                    assertThat(command.getResponses()).singleElement()
                        .satisfies(p -> assertThat(p.getParameterCode()).isEqualTo("result"));
                });
        }

        @Test
        @DisplayName("null 模型返 null,空子列表不炸")
        void toleratesNullAndEmptyBranches() {
            assertThat(ProductModelProtocolConverter.toProtocolModel(null)).isNull();

            ProductModelCacheVO bare = ProductModelCacheVO.builder()
                .productIdentification("P1")
                .services(List.of(ProductServiceParamVO.builder().serviceCode("s").build()))
                .build();
            ProductModelResultVO result = ProductModelProtocolConverter.toProtocolModel(bare);
            assertThat(result.getServices()).singleElement().satisfies(service -> {
                assertThat(service.getProperties()).isEmpty();
                assertThat(service.getCommands()).isEmpty();
            });
        }
    }

    private static ProductModelCacheVO sampleModel() {
        ProductCommandRequestParamVO request = ProductCommandRequestParamVO.builder()
            .parameterCode("target").parameterName("目标温度").datatype("int")
            .serviceId(9L).commandId(8L).createdOrgId(7L)
            .build();
        ProductCommandResponseParamVO response = ProductCommandResponseParamVO.builder()
            .parameterCode("result").parameterName("执行结果").datatype("string")
            .serviceId(9L).commandId(8L).createdOrgId(7L)
            .build();
        ProductCommandParamVO command = ProductCommandParamVO.builder()
            .commandCode("SET_TEMP").commandName("设置温度")
            .serviceId(9L).createdOrgId(7L)
            .requests(List.of(request)).responses(List.of(response))
            .build();
        ProductPropertyParamVO property = ProductPropertyParamVO.builder()
            .propertyCode("temp").propertyName("温度").datatype("decimal").unit("C")
            .serviceId(9L).createdOrgId(7L)
            .build();
        ProductServiceParamVO service = ProductServiceParamVO.builder()
            .serviceCode("temperature").serviceName("温度服务").serviceStatus(0)
            .productId(6L).createdOrgId(7L)
            .properties(List.of(property)).commands(List.of(command))
            .build();
        return ProductModelCacheVO.builder()
            .tenantId(5L).templateId(4L)
            .productIdentification("P1").productName("温控器").activeVersionNo("v1")
            .services(List.of(service))
            .build();
    }
}
