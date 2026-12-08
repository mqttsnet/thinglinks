package com.mqttsnet.thinglinks.mqs.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.device.manager.DeviceManager;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportContext;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportPostProcessor;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoDeviceDataReportParam;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.tds.facade.TdsFacade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@DisplayName("设备数据处理服务")
class DeviceDataProcessingServiceImplTest {

    @Test
    @DisplayName("没有后置处理器时不构造物模型桥接结果")
    void skipsBridgeResultConstructionWhenNoPostProcessorExists() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        ProductModelCacheVO productModel = mock(ProductModelCacheVO.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, Collections.emptyList());

        DeviceCacheVO deviceCache = DeviceCacheVO.builder()
            .tenantId(1L)
            .productIdentification("product-1")
            .deviceIdentification("device-1")
            .boundProductVersionNo("v1")
            .build();
        when(cacheDataHelper.getDeviceCacheVO("device-1")).thenReturn(Optional.of(deviceCache));
        when(cacheDataHelper.resolveProductModelByVersionNo("product-1", "v1"))
            .thenReturn(Optional.of(productModel));
        when(productModel.getProductType()).thenReturn(1);

        TopoDeviceDataReportParam report = TopoDeviceDataReportParam.builder()
            .devices(Collections.singletonList(
                TopoDeviceDataReportParam.DeviceS.builder()
                    .deviceId("device-1")
                    .services(Collections.emptyList())
                    .build()))
            .build();

        assertThatCode(() -> service.processDeviceDataReport(report)).doesNotThrowAnyException();
        verify(productModel, never()).getServices();
    }

    @Test
    @DisplayName("多个服务上报不再逐条调用 TDS 单条写接口")
    void doesNotInsertEachServiceIndividually() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, Collections.emptyList());

        DeviceCacheVO deviceCache = DeviceCacheVO.builder()
            .tenantId(1L)
            .productIdentification("product-1")
            .deviceIdentification("device-1")
            .boundProductVersionNo("v1")
            .build();
        when(cacheDataHelper.getDeviceCacheVO("device-1")).thenReturn(Optional.of(deviceCache));
        when(cacheDataHelper.resolveProductModelByVersionNo("product-1", "v1"))
            .thenReturn(Optional.of(productModel("temperature", "humidity")));
        when(tdsFacade.batchInsertTableData(any())).thenReturn(R.success());

        TopoDeviceDataReportParam report = TopoDeviceDataReportParam.builder()
            .devices(List.of(TopoDeviceDataReportParam.DeviceS.builder()
                .deviceId("device-1")
                .services(List.of(
                    reportedService("temperature", 20),
                    reportedService("humidity", 60)))
                .build()))
            .build();

        service.processDeviceDataReport(report);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TableDTO>> batchCaptor = ArgumentCaptor.forClass(List.class);
        verify(tdsFacade).batchInsertTableData(batchCaptor.capture());
        verify(tdsFacade, never()).insertTableData(any());
        verify(tdsFacade, never()).createSubTable(any());

        List<TableDTO> batch = batchCaptor.getValue();
        assertThat(batch).hasSize(2);
        assertThat(batch)
            .allSatisfy(table -> {
                assertThat(table.getTagsFieldValues())
                    .singleElement()
                    .satisfies(tag -> {
                        assertThat(tag.getFieldName()).isEqualTo("device_identification");
                        assertThat(tag.getFieldValue()).isEqualTo("device-1");
                    });
                assertThat(table.getSchemaFieldValues())
                    .extracting(field -> field.getFieldName())
                    .containsExactly("ts", "event_time", "value");
            });
    }

    @Test
    @DisplayName("TDS Facade 批量契约必须由部署实现原生批量能力")
    void requiresNativeFacadeBatchImplementation() throws NoSuchMethodException {
        assertThat(TdsFacade.class
            .getMethod("batchInsertTableData", List.class)
            .isDefault())
            .isFalse();
    }

    @Test
    @DisplayName("TDS 批量写入失败时向上抛出异常且不触发后置处理器")
    void propagatesBatchInsertFailureWithoutPublishingPostProcessors() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        DeviceDataReportPostProcessor postProcessor = mock(DeviceDataReportPostProcessor.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, List.of(postProcessor));
        stubDeviceAndModel(cacheDataHelper, productModel("temperature"));
        // 必须显式启用:否则处理器在数据准备阶段就被跳过,本用例会因为错误的原因通过
        when(postProcessor.enabled()).thenReturn(true);
        when(tdsFacade.batchInsertTableData(any())).thenReturn(R.fail("tdengine unavailable"));

        assertThatThrownBy(() ->
            service.processDeviceDataReport(report(reportedService("temperature", 20))))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("tdengine unavailable");

        verify(tdsFacade).batchInsertTableData(any());
        verify(postProcessor, never()).supports(any(DeviceDataReportContext.class));
        verify(postProcessor, never()).onReported(any(DeviceDataReportContext.class));
    }

    @Test
    @DisplayName("处理器未启用时跳过物模型结果组装且不影响落库")
    void skipsBridgeResultConstructionWhenPostProcessorDisabled() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        DeviceDataReportPostProcessor postProcessor = mock(DeviceDataReportPostProcessor.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, List.of(postProcessor));
        stubDeviceAndModel(cacheDataHelper, productModel("temperature"));
        when(postProcessor.enabled()).thenReturn(false);
        when(tdsFacade.batchInsertTableData(any())).thenReturn(R.success());

        service.processDeviceDataReport(report(reportedService("temperature", 20)));

        // 落库不受影响
        verify(tdsFacade).batchInsertTableData(any());
        // supports 走不到,说明 pendingPostProcesses 为空 ── 结构化结果根本没被组装
        verify(postProcessor, never()).supports(any(DeviceDataReportContext.class));
        verify(postProcessor, never()).onReported(any(DeviceDataReportContext.class));
    }

    @Test
    @DisplayName("后置处理结果只包含本次命中的服务和有效属性")
    void publishesOnlyMatchedReportedValues() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        DeviceDataReportPostProcessor postProcessor = mock(DeviceDataReportPostProcessor.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, List.of(postProcessor));
        stubDeviceAndModel(cacheDataHelper, productModel("temperature", "humidity"));
        when(postProcessor.enabled()).thenReturn(true);
        when(postProcessor.supports(any())).thenReturn(true);
        when(tdsFacade.batchInsertTableData(any())).thenReturn(R.success());

        service.processDeviceDataReport(report(reportedService("temperature", 20)));

        ArgumentCaptor<DeviceDataReportContext> contextCaptor =
            ArgumentCaptor.forClass(DeviceDataReportContext.class);
        verify(postProcessor).onReported(contextCaptor.capture());
        assertThat(contextCaptor.getValue().getNormalized().getServices())
            .singleElement()
            .satisfies(reported -> {
                assertThat(reported.getServiceCode()).isEqualTo("temperature");
                assertThat(reported.getProperties())
                    .singleElement()
                    .satisfies(property -> {
                        assertThat(property.getPropertyCode()).isEqualTo("value");
                        assertThat(property.getPropertyValue()).isEqualTo(20);
                    });
            });
    }

    @Test
    @DisplayName("没有匹配的有效属性时不构造时间戳空行")
    void doesNotInsertTimestampOnlyRows() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, Collections.emptyList());
        stubDeviceAndModel(cacheDataHelper, productModel("temperature"));
        TopoDeviceDataReportParam.DeviceS.Services unknownProperty =
            TopoDeviceDataReportParam.DeviceS.Services.builder()
                .serviceCode("temperature")
                .data("{\"unknown\":20}")
                .eventTime(System.currentTimeMillis())
                .build();

        service.processDeviceDataReport(report(unknownProperty));

        verify(tdsFacade, never()).batchInsertTableData(any());
    }

    @Test
    @DisplayName("空设备服务和属性条目被忽略且不影响有效数据写入")
    void ignoresInvalidEntriesAndWritesValidReportedData() {
        TdsFacade tdsFacade = mock(TdsFacade.class);
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceManager deviceManager = mock(DeviceManager.class);
        DeviceDataProcessingServiceImpl service = new DeviceDataProcessingServiceImpl(
            tdsFacade, cacheDataHelper, deviceManager, Collections.emptyList());
        ProductServiceParamVO temperatureModel = ProductServiceParamVO.builder()
            .serviceCode("temperature")
            .properties(java.util.Arrays.asList(
                null,
                ProductPropertyParamVO.builder()
                    .propertyCode("value")
                    .datatype("INT")
                    .build()))
            .build();
        ProductModelCacheVO productModel = ProductModelCacheVO.builder()
            .productType(1)
            .services(java.util.Arrays.asList(null, temperatureModel))
            .build();
        stubDeviceAndModel(cacheDataHelper, productModel);
        when(tdsFacade.batchInsertTableData(any())).thenReturn(R.success());

        TopoDeviceDataReportParam report = TopoDeviceDataReportParam.builder()
            .devices(java.util.Arrays.asList(
                null,
                TopoDeviceDataReportParam.DeviceS.builder()
                    .deviceId("device-1")
                    .services(java.util.Arrays.asList(
                        null,
                        reportedServiceMap("temperature", 20)))
                    .build()))
            .build();

        service.processDeviceDataReport(report);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TableDTO>> batchCaptor = ArgumentCaptor.forClass(List.class);
        verify(tdsFacade).batchInsertTableData(batchCaptor.capture());
        assertThat(batchCaptor.getValue()).singleElement()
            .satisfies(table -> assertThat(table.getSchemaFieldValues())
                .extracting(field -> field.getFieldName())
                .containsExactly("ts", "event_time", "value"));
    }

    private void stubDeviceAndModel(
        LinkCacheDataHelper cacheDataHelper, ProductModelCacheVO productModel) {
        DeviceCacheVO deviceCache = DeviceCacheVO.builder()
            .tenantId(1L)
            .productIdentification("product-1")
            .deviceIdentification("device-1")
            .boundProductVersionNo("v1")
            .build();
        when(cacheDataHelper.getDeviceCacheVO("device-1")).thenReturn(Optional.of(deviceCache));
        when(cacheDataHelper.resolveProductModelByVersionNo("product-1", "v1"))
            .thenReturn(Optional.of(productModel));
    }

    private TopoDeviceDataReportParam report(
        TopoDeviceDataReportParam.DeviceS.Services... services) {
        return TopoDeviceDataReportParam.builder()
            .devices(List.of(TopoDeviceDataReportParam.DeviceS.builder()
                .deviceId("device-1")
                .services(List.of(services))
                .build()))
            .build();
    }

    private ProductModelCacheVO productModel(String... serviceCodes) {
        List<ProductServiceParamVO> services = java.util.Arrays.stream(serviceCodes)
            .map(serviceCode -> ProductServiceParamVO.builder()
                .serviceCode(serviceCode)
                .properties(List.of(ProductPropertyParamVO.builder()
                    .propertyCode("value")
                    .datatype("INT")
                    .build()))
                .build())
            .toList();
        return ProductModelCacheVO.builder()
            .productType(1)
            .services(services)
            .build();
    }

    private TopoDeviceDataReportParam.DeviceS.Services reportedService(String serviceCode, int value) {
        return TopoDeviceDataReportParam.DeviceS.Services.builder()
            .serviceCode(serviceCode)
            .data("{\"value\":" + value + "}")
            .eventTime(System.currentTimeMillis())
            .build();
    }

    private TopoDeviceDataReportParam.DeviceS.Services reportedServiceMap(
        String serviceCode, int value) {
        return TopoDeviceDataReportParam.DeviceS.Services.builder()
            .serviceCode(serviceCode)
            .data(Map.of("value", value))
            .eventTime(System.currentTimeMillis())
            .build();
    }
}
