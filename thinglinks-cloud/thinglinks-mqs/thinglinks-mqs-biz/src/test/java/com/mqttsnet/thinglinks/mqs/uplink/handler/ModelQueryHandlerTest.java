package com.mqttsnet.thinglinks.mqs.uplink.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.protocol.factory.ProtocolMessageAdapter;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.device.service.DeviceQueryService;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import com.mqttsnet.thinglinks.mqs.uplink.handler.support.ModelQueryProperties;
import com.mqttsnet.thinglinks.mqs.uplink.handler.support.ProductModelQueryAssembler;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.productversion.entity.ProductVersion;
import com.mqttsnet.thinglinks.productversion.enumeration.ProductVersionStatusEnum;
import com.mqttsnet.thinglinks.productversion.service.ProductVersionQueryService;
import com.mqttsnet.thinglinks.protocol.enumeration.ProductModelQueryStatusEnum;
import com.mqttsnet.thinglinks.protocol.vo.param.ProductModelQueryParam;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelQueryResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("物模型查询 Topic 处理器")
class ModelQueryHandlerTest {

    private static final String OWN_PRODUCT = "P_OWN";
    private static final String SUB_PRODUCT = "P_SUB";
    private static final String OTHER_PRODUCT = "P_OTHER";
    private static final String GATEWAY_ID = "gw-001";
    private static final String BOUND_VERSION = "ver-bound";

    private LinkCacheDataHelper linkCacheDataHelper;
    private DeviceQueryService deviceQueryService;
    private ProductVersionQueryService productVersionQueryService;
    private ModelQueryHandler handler;

    @BeforeEach
    void setUp() {
        linkCacheDataHelper = mock(LinkCacheDataHelper.class);
        deviceQueryService = mock(DeviceQueryService.class);
        productVersionQueryService = mock(ProductVersionQueryService.class);
        ModelQueryProperties properties = new ModelQueryProperties();
        handler = new ModelQueryHandler(
            linkCacheDataHelper,
            mock(DeviceOpenInnerFacade.class),
            mock(ProtocolMessageAdapter.class),
            deviceQueryService,
            productVersionQueryService,
            new ProductModelQueryAssembler(properties));
    }

    @Nested
    @DisplayName("topic 匹配")
    class TopicPattern {

        @Test
        @DisplayName("只吃 model/query,不误吃 topo/query 与响应主题")
        void matchesOnlyModelQuery() {
            String pattern = handler.topicPattern();
            assertThat("/v1/devices/gw-001/model/query".matches(pattern)).isTrue();
            assertThat("/v1/devices/gw-001/model/queryResponse".matches(pattern)).isFalse();
            assertThat("/v1/devices/gw-001/topo/query".matches(pattern)).isFalse();
            assertThat("/v1/devices/gw-001/model/query/extra".matches(pattern)).isFalse();
        }
    }

    @Nested
    @DisplayName("版本解析")
    class VersionResolution {

        @Test
        @DisplayName("不带任何参数时用设备自己的绑定版本")
        void fallsBackToBoundVersion() throws Exception {
            givenSnapshot(OWN_PRODUCT, BOUND_VERSION);

            ProductModelQueryResultVO result = process(null, device(BOUND_VERSION));

            assertThat(result.getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.SUCCESS.getValue());
            assertThat(result.getProductIdentification()).isEqualTo(OWN_PRODUCT);
            assertThat(result.getVersionNo()).isEqualTo(BOUND_VERSION);
            assertThat(result.getModel()).isNotNull();
        }

        @Test
        @DisplayName("显式传版本时以请求为准,不被绑定版本覆盖")
        void honoursExplicitVersion() throws Exception {
            givenVersionStatus(OWN_PRODUCT, "ver-history", ProductVersionStatusEnum.PUBLISHED);
            givenSnapshot(OWN_PRODUCT, "ver-history");

            ProductModelQueryResultVO result = process(
                ProductModelQueryParam.builder().versionNo("ver-history").build(), device(BOUND_VERSION));

            assertThat(result.getVersionNo()).isEqualTo("ver-history");
        }

        @Test
        @DisplayName("存量设备绑定版本为空时走产品兜底,灰度期优先稳定版而非灰度版")
        void fallsBackToPreviousFullVersionDuringCanary() throws Exception {
            when(linkCacheDataHelper.getProductCacheVO(OWN_PRODUCT))
                .thenReturn(Optional.of(ProductCacheVO.builder()
                    .productIdentification(OWN_PRODUCT)
                    .activeVersionNo("ver-canary")
                    .previousFullVersionNo("ver-stable")
                    .build()));
            givenSnapshot(OWN_PRODUCT, "ver-stable");

            ProductModelQueryResultVO result = process(null, device(null));

            assertThat(result.getVersionNo()).isEqualTo("ver-stable");
        }

        @Test
        @DisplayName("非灰度期产品兜底取激活版本")
        void fallsBackToActiveVersionOutsideCanary() throws Exception {
            when(linkCacheDataHelper.getProductCacheVO(OWN_PRODUCT))
                .thenReturn(Optional.of(ProductCacheVO.builder()
                    .productIdentification(OWN_PRODUCT)
                    .activeVersionNo("ver-active")
                    .build()));
            givenSnapshot(OWN_PRODUCT, "ver-active");

            assertThat(process(null, device(null)).getVersionNo()).isEqualTo("ver-active");
        }

        @Test
        @DisplayName("版本彻底解析不出时返回参数非法")
        void reportsInvalidParamWhenVersionUnresolved() throws Exception {
            ProductModelQueryResultVO result = process(null, device(null));

            assertThat(result.getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.INVALID_PARAM.getValue());
            assertThat(result.getModel()).isNull();
        }
    }

    @Nested
    @DisplayName("归属校验")
    class Authorization {

        @Test
        @DisplayName("查自己的产品直接放行,不查库")
        void allowsOwnProductWithoutQuery() throws Exception {
            givenVersionStatus(OWN_PRODUCT, BOUND_VERSION, ProductVersionStatusEnum.PUBLISHED);
            givenSnapshot(OWN_PRODUCT, BOUND_VERSION);

            process(ProductModelQueryParam.builder()
                .productIdentification(OWN_PRODUCT).versionNo(BOUND_VERSION).build(), device(BOUND_VERSION));

            verify(deviceQueryService, never()).existsSubDeviceUnderGateway(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        }

        @Test
        @DisplayName("查自己网关下子设备的产品放行")
        void allowsSubDeviceProduct() throws Exception {
            when(deviceQueryService.existsSubDeviceUnderGateway(GATEWAY_ID, SUB_PRODUCT)).thenReturn(true);
            givenVersionStatus(SUB_PRODUCT, "ver-sub", ProductVersionStatusEnum.PUBLISHED);
            givenSnapshot(SUB_PRODUCT, "ver-sub");

            ProductModelQueryResultVO result = process(ProductModelQueryParam.builder()
                .productIdentification(SUB_PRODUCT).versionNo("ver-sub").build(), device(BOUND_VERSION));

            assertThat(result.getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.SUCCESS.getValue());
            assertThat(result.getProductIdentification()).isEqualTo(SUB_PRODUCT);
        }

        @Test
        @DisplayName("查无关产品拒绝,且不触碰快照缓存(不泄露产品是否存在)")
        void rejectsUnrelatedProduct() throws Exception {
            when(deviceQueryService.existsSubDeviceUnderGateway(GATEWAY_ID, OTHER_PRODUCT)).thenReturn(false);

            ProductModelQueryResultVO result = process(ProductModelQueryParam.builder()
                .productIdentification(OTHER_PRODUCT).versionNo("ver-x").build(), device(BOUND_VERSION));

            assertThat(result.getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.FORBIDDEN.getValue());
            assertThat(result.getModel()).isNull();
            verify(linkCacheDataHelper, never()).resolveProductModelByVersionNo(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        }
    }

    @Nested
    @DisplayName("版本状态")
    class VersionStatus {

        @Test
        @DisplayName("显式请求草稿版本被拒 —— 草稿从未发布,不能下发给设备")
        void refusesExplicitDraftVersion() throws Exception {
            givenVersionStatus(OWN_PRODUCT, "ver-draft", ProductVersionStatusEnum.DRAFT);
            givenSnapshot(OWN_PRODUCT, "ver-draft");

            ProductModelQueryResultVO result = process(
                ProductModelQueryParam.builder().versionNo("ver-draft").build(), device(BOUND_VERSION));

            assertThat(result.getStatusCode())
                .isEqualTo(ProductModelQueryStatusEnum.VERSION_NOT_PUBLISHED.getValue());
            assertThat(result.getModel()).isNull();
        }

        @Test
        @DisplayName("显式请求影子版本放行 —— 生产上确有设备绑在影子版本")
        void allowsExplicitShadowVersion() throws Exception {
            givenVersionStatus(OWN_PRODUCT, "ver-shadow", ProductVersionStatusEnum.SHADOW);
            givenSnapshot(OWN_PRODUCT, "ver-shadow");

            ProductModelQueryResultVO result = process(
                ProductModelQueryParam.builder().versionNo("ver-shadow").build(), device(BOUND_VERSION));

            assertThat(result.getStatusCode()).isEqualTo(ProductModelQueryStatusEnum.SUCCESS.getValue());
            assertThat(result.getVersionNo()).isEqualTo("ver-shadow");
        }

        @Test
        @DisplayName("走绑定版本时不查版本状态 —— 云侧自己推导的版本天然可信")
        void skipsStatusCheckForDerivedVersion() throws Exception {
            givenSnapshot(OWN_PRODUCT, BOUND_VERSION);

            process(null, device(BOUND_VERSION));

            verify(productVersionQueryService, never()).findByProductIdentificationAndVersionNo(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        }
    }

    @Nested
    @DisplayName("快照缺失")
    class SnapshotMissing {

        @Test
        @DisplayName("该版本没有已发布快照时返回快照不存在")
        void reportsSnapshotNotFound() throws Exception {
            ProductModelQueryResultVO result = process(null, device(BOUND_VERSION));

            assertThat(result.getStatusCode())
                .isEqualTo(ProductModelQueryStatusEnum.SNAPSHOT_NOT_FOUND.getValue());
            assertThat(result.getVersionNo()).isEqualTo(BOUND_VERSION);
            assertThat(result.getModel()).isNull();
        }
    }

    private ProductModelQueryResultVO process(ProductModelQueryParam param, DeviceCacheVO device) throws Exception {
        String json = handler.processingTopicMessage(new ModelQueryHandler.ModelQueryContext(param, device));
        return JSON.parseObject(json, ProductModelQueryResultVO.class);
    }

    private void givenVersionStatus(String productIdentification, String versionNo,
                                    ProductVersionStatusEnum status) {
        when(productVersionQueryService.findByProductIdentificationAndVersionNo(productIdentification, versionNo))
            .thenReturn(Optional.of(new ProductVersion()
                .setProductIdentification(productIdentification)
                .setVersionNo(versionNo)
                .setVersionStatus(status.getValue())));
    }

    private void givenSnapshot(String productIdentification, String versionNo) {
        when(linkCacheDataHelper.resolveProductModelByVersionNo(productIdentification, versionNo))
            .thenReturn(Optional.of(ProductModelCacheVO.builder()
                .tenantId(1L)
                .productIdentification(productIdentification)
                .activeVersionNo(versionNo)
                .services(List.of(ProductServiceParamVO.builder().serviceCode("svc").build()))
                .build()));
    }

    private DeviceCacheVO device(String boundProductVersionNo) {
        return DeviceCacheVO.builder()
            .deviceIdentification(GATEWAY_ID)
            .productIdentification(OWN_PRODUCT)
            .boundProductVersionNo(boundProductVersionNo)
            .encryptMethod(0)
            .build();
    }
}
