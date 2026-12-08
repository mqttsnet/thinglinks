package com.mqttsnet.thinglinks.mqs.service.impl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.basic.tds.utils.TdsUtils;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.basic.utils.DateUtils;
import com.mqttsnet.basic.utils.StringUtils;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.device.manager.DeviceManager;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportContext;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportPostProcessor;
import com.mqttsnet.thinglinks.mqs.service.DeviceDataProcessingService;
import com.mqttsnet.thinglinks.product.enumeration.ProductTypeEnum;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.result.ProductPropertyResultVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.productservice.vo.result.ProductServiceResultVO;
import com.mqttsnet.thinglinks.productversion.util.ProductTdsNamer;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoDeviceDataReportParam;
import com.mqttsnet.thinglinks.tds.facade.TdsFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Description:
 * 设备数据处理服务实现类
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/10/27
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceDataProcessingServiceImpl implements DeviceDataProcessingService {

    private final TdsFacade tdsApi;

    private final LinkCacheDataHelper linkCacheDataHelper;

    /**
     * 兜底写回 device.bound_product_version_no 用:设备 boundProductVersionNo 为空且本次上报靠
     * productCacheVO.activeVersionNo 兜底解析出版本号时,异步把它写回 DB,避免每次上报都走兜底分支,后续路由稳定。
     */
    private final DeviceManager deviceManager;

    /**
     * 数据上报后置处理器链(SPI)── 物模型匹配落库后触发，默认实现发布结构化设备事件；
     * 二开可再注册 {@code @Component} 实现自定义输出。无实现时为空列表,零开销。
     */
    private final List<DeviceDataReportPostProcessor> dataReportPostProcessors;


    /**
     * 处理一次设备数据上报。
     *
     * <p>方法按设备绑定版本解析物模型，生成一批携带 {@code USING/TAGS} 的 TDS
     * 写入计划，由时序库在一次批量写入中落到对应子表（缺失时按引擎能力自动创建）
     * 子表。最终写入成功后才触发可选后置处理器。任一设备或服务数据无效时仅跳过
     * 对应数据，不影响同批次中的其他有效数据。</p>
     *
     * @param dataReportParam 标准化后的设备数据上报参数
     */
    @Override
    public void processDeviceDataReport(TopoDeviceDataReportParam dataReportParam) {
        if (Objects.isNull(dataReportParam) || CollUtil.isEmpty(dataReportParam.getDevices())) {
            return;
        }

        ReportWritePlan writePlan = new ReportWritePlan(hasEnabledPostProcessor());

        // 此处必须保持顺序 Stream：设备处理依赖租户上下文，且写入计划和后置结果需要保持原始上报顺序。
        dataReportParam.getDevices().stream()
            .filter(this::hasReportedServices)
            .map(this::resolveDeviceWriteContext)
            .flatMap(Optional::stream)
            .forEach(context -> prepareDeviceWrites(context, writePlan));

        if (writePlan.isEmpty()) {
            return;
        }

        R insertedResult = tdsApi.batchInsertTableData(writePlan.tableWrites());
        if (insertedResult == null || !insertedResult.getIsSuccess()) {
            // 必须上抛:静默 return 会让这条 record 被判定为成功并 ACK,设备数据无声无息地丢掉。
            // 抛出后由上游 consumer 隔离进 DLT,可查可重投。
            String failureMsg = insertedResult == null ? "tds response is null" : insertedResult.getMsg();
            log.error("batch insert table data failed, tableCount={} insertedResult={}", writePlan.tableWrites().size(), JSON.toJSONString(insertedResult));
            throw new IllegalStateException("batch insert table data failed: " + failureMsg);
        }

        // 后置处理器仅消费已成功落库的数据，避免桥接链路收到主存储失败的“幽灵事件”。
        writePlan.pendingPostProcesses().forEach(this::publishPendingPostProcess);
    }


    /**
     * 是否有处理器当前处于启用状态。
     *
     * <p>只要全部处理器都未启用,本次上报就跳过物模型结构化结果的组装 ── 那些 Bean 转换
     * 最终只会被丢弃。开关可在运行期改(Nacos 刷新),因此每条上报都要重新判定,
     * 不能在构造期缓存;处理器数量是个位数,普通循环的开销可以忽略。
     *
     * @return 存在启用的处理器时返回 {@code true}
     */
    private boolean hasEnabledPostProcessor() {
        for (DeviceDataReportPostProcessor processor : dataReportPostProcessors) {
            if (processor.enabled()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断设备上报是否具备继续处理所需的最小数据。
     *
     * @param device 设备上报数据
     * @return 设备、设备标识和服务列表均有效时返回 {@code true}
     */
    private boolean hasReportedServices(TopoDeviceDataReportParam.DeviceS device) {
        return device != null && StrUtil.isNotBlank(device.getDeviceId()) && CollUtil.isNotEmpty(device.getServices());
    }

    /**
     * 解析单个设备生成写入所需的完整上下文。
     *
     * @param device 设备上报数据
     * @return 缓存、绑定版本和物模型均可解析时返回写入上下文，否则返回空
     */
    private Optional<DeviceWriteContext> resolveDeviceWriteContext(TopoDeviceDataReportParam.DeviceS device) {
        return resolveDeviceCache(device).flatMap(deviceCache -> resolveDeviceWriteContext(device, deviceCache));
    }

    /**
     * 根据设备标识读取设备缓存。
     *
     * @param device 设备上报数据
     * @return 命中的设备缓存；设备不存在时返回空并记录告警
     */
    private Optional<DeviceCacheVO> resolveDeviceCache(TopoDeviceDataReportParam.DeviceS device) {
        Optional<DeviceCacheVO> deviceCache = linkCacheDataHelper.getDeviceCacheVO(device.getDeviceId());
        if (deviceCache.isEmpty()) {
            log.debug("processingDeviceDataTopic Device not found:{}", device.getDeviceId());
        }
        return deviceCache;
    }

    /**
     * 基于设备缓存继续解析设备绑定版本和对应版本的产品物模型。
     *
     * @param device      设备上报数据
     * @param deviceCache 设备缓存
     * @return 可用于生成 TDS 写入的设备上下文，解析失败时返回空
     */
    private Optional<DeviceWriteContext> resolveDeviceWriteContext(TopoDeviceDataReportParam.DeviceS device, DeviceCacheVO deviceCache) {
        Optional<String> boundProductVersionNo = resolveBoundProductVersion(deviceCache);
        if (boundProductVersionNo.isEmpty()) {
            log.error("processingDeviceDataTopic boundProductVersionNo cannot be resolved, deviceId:{} productIdentification:{}", device.getDeviceId(), deviceCache.getProductIdentification());
            return Optional.empty();
        }

        return boundProductVersionNo.flatMap(versionNo ->
            resolveProductModel(device, deviceCache, versionNo).flatMap(productModel -> buildDeviceWriteContext(device, deviceCache, versionNo, productModel)));
    }

    /**
     * 按产品标识和设备绑定版本读取不可变的产品物模型快照。
     *
     * @param device      设备上报数据，用于补充诊断日志
     * @param deviceCache 设备缓存
     * @param versionNo   设备绑定的产品版本序号
     * @return 对应版本的产品物模型；缓存和数据库均未命中时返回空
     */
    private Optional<ProductModelCacheVO> resolveProductModel(TopoDeviceDataReportParam.DeviceS device, DeviceCacheVO deviceCache, String versionNo) {

        Optional<ProductModelCacheVO> productModel = linkCacheDataHelper.resolveProductModelByVersionNo(deviceCache.getProductIdentification(), versionNo);
        if (productModel.isEmpty()) {
            log.warn("processingDeviceDataTopic Product Model not found (cache + DB miss), productIdentification:{} versionNo:{} tenantId={} deviceId={}", deviceCache.getProductIdentification(), versionNo, deviceCache.getTenantId(), device.getDeviceId());
            return Optional.empty();
        }
        return productModel;
    }

    /**
     * 校验产品物模型并构建设备级写入上下文。
     *
     * @param device                设备上报数据
     * @param deviceCache           设备缓存
     * @param boundProductVersionNo 设备绑定的产品版本序号
     * @param productModel          对应版本的产品物模型
     * @return 产品类型和服务索引有效时返回设备写入上下文，否则返回空
     */
    private Optional<DeviceWriteContext> buildDeviceWriteContext(TopoDeviceDataReportParam.DeviceS device, DeviceCacheVO deviceCache, String boundProductVersionNo, ProductModelCacheVO productModel) {
        if (productModel.getProductType() == null) {
            log.warn("processingDeviceDataTopic productType is null on snapshot, deviceId:{} productIdentification:{} versionNo:{}", device.getDeviceId(), deviceCache.getProductIdentification(), boundProductVersionNo);
            return Optional.empty();
        }
        Map<String, ProductServiceParamVO> modelServices = indexModelServices(productModel);
        if (modelServices.isEmpty()) {
            return Optional.empty();
        }
        String productTypeDesc = ProductTypeEnum.valueOf(productModel.getProductType()).getDesc();
        return Optional.of(new DeviceWriteContext(device, deviceCache, boundProductVersionNo, productModel, productTypeDesc, modelServices));
    }

    /**
     * 将一个设备上报中的有效服务转换为 TDS 写入项和可选后置处理结果。
     *
     * <p>服务列表只顺序扫描一次，TDS 字段与后置事件结果在同一轮完成，避免重复遍历。</p>
     *
     * @param context   设备写入上下文
     * @param writePlan 当前批次的写入计划
     */
    private void prepareDeviceWrites(DeviceWriteContext context, ReportWritePlan writePlan) {
        List<ProductServiceResultVO> serviceResults = writePlan.postProcessingRequired() ? new ArrayList<>(context.device().getServices().size()) : Collections.emptyList();

        // 单次顺序遍历同时生成 TDS 写入和可选后置结果，避免为设备事件再次扫描全部服务。
        context.device().getServices().stream()
            .map(reportedService -> prepareServiceWrite(reportedService, context, writePlan.postProcessingRequired()))
            .flatMap(Optional::stream)
            .forEach(preparedWrite -> {
                writePlan.add(preparedWrite);
                preparedWrite.serviceResult().ifPresent(serviceResults::add);
            });

        writePlan.addPostProcess(context, serviceResults);
    }

    /**
     * 解析设备本次上报应使用的产品版本。
     *
     * <p>始终优先使用设备已绑定的 {@code boundProductVersionNo}。只有设备绑定版本为空时，
     * 才惰性执行兼容性兜底解析，已有绑定版本不会被产品当前版本覆盖。</p>
     *
     * @param deviceCache 设备缓存
     * @return 设备绑定版本，或为存量空版本设备解析出的兜底版本
     */
    private Optional<String> resolveBoundProductVersion(DeviceCacheVO deviceCache) {
        return Optional.ofNullable(deviceCache.getBoundProductVersionNo())
            .filter(StrUtil::isNotBlank)
            .or(() -> resolveAndBackfillMissingBoundVersion(deviceCache));
    }

    /**
     * 为缺少绑定版本的存量设备解析兼容版本并安排异步回写。
     *
     * <p>灰度期间优先选择 {@code previousFullVersionNo} 对应的稳定版本；非灰度期间使用
     * {@code activeVersionNo}。该方法只由设备绑定版本为空的兜底分支调用。</p>
     *
     * @param deviceCache 缺少绑定版本的设备缓存
     * @return 可用的兼容版本；产品不存在或没有可用版本时返回空
     */
    private Optional<String> resolveAndBackfillMissingBoundVersion(DeviceCacheVO deviceCache) {
        // 灰度期优先稳定版，避免未绑定版本的存量设备误把数据写入 active 灰度表。
        return linkCacheDataHelper
            .getProductCacheVO(deviceCache.getProductIdentification())
            .map(product -> StrUtil.blankToDefault(product.getPreviousFullVersionNo(), product.getActiveVersionNo()))
            .filter(StrUtil::isNotBlank)
            .map(version -> scheduleBoundProductVersionBackfill(deviceCache, version));
    }

    /**
     * 异步安排设备绑定版本回写，并原样返回已解析版本以便继续当前上报。
     *
     * @param deviceCache           设备缓存
     * @param boundProductVersionNo 兜底解析出的产品版本序号
     * @return 传入的产品版本序号
     */
    private String scheduleBoundProductVersionBackfill(DeviceCacheVO deviceCache, String boundProductVersionNo) {
        asyncBackfillBoundProductVersion(deviceCache.getDeviceIdentification(), boundProductVersionNo);
        return boundProductVersionNo;
    }

    /**
     * 将产品物模型服务按服务编码建立索引。
     *
     * <p>索引让上报服务与模型服务从嵌套扫描降为按编码直接查找；重复编码保持后出现的定义。</p>
     *
     * @param productModel 产品物模型
     * @return 服务编码到模型服务的映射，无有效服务时返回空映射
     */
    private Map<String, ProductServiceParamVO> indexModelServices(ProductModelCacheVO productModel) {
        return Optional.ofNullable(productModel.getServices())
            .orElseGet(Collections::emptyList)
            .stream()
            .filter(Objects::nonNull)
            .filter(service -> StrUtil.isNotBlank(service.getServiceCode()))
            .collect(Collectors.toMap(ProductServiceParamVO::getServiceCode, Function.identity(), (existing, replacement) -> replacement, HashMap::new));
    }

    /**
     * 将单个上报服务转换为一条可执行的 TDS 写入。
     *
     * @param reportedService        设备上报的服务数据
     * @param context                设备写入上下文
     * @param postProcessingRequired 是否需要同时构造后置处理结果
     * @return 服务和属性均命中物模型时返回准备好的写入，否则返回空
     */
    private Optional<PreparedServiceWrite> prepareServiceWrite(TopoDeviceDataReportParam.DeviceS.Services reportedService, DeviceWriteContext context, boolean postProcessingRequired) {
        if (reportedService == null || StrUtil.isBlank(reportedService.getServiceCode()) || reportedService.getData() == null) {
            return Optional.empty();
        }
        ProductServiceParamVO modelService = context.modelServices().get(reportedService.getServiceCode());
        if (modelService == null || CollUtil.isEmpty(modelService.getProperties())) {
            log.debug("reported service is not present in product model, device={} service={}", context.deviceCache().getDeviceIdentification(), reportedService.getServiceCode());
            return Optional.empty();
        }

        return resolveServiceData(reportedService.getData())
            .map(data -> mapReportedProperties(modelService, data, postProcessingRequired))
            .filter(PropertyMapping::hasBusinessFields)
            .map(propertyMapping -> buildPreparedServiceWrite(reportedService, modelService, propertyMapping, context));
    }

    /**
     * 按物模型属性过滤和映射本次服务上报的有效字段。
     *
     * <p>属性列表只扫描一次；未启用后置处理时仅构造 TDS 字段，不构造桥接属性对象。</p>
     *
     * @param modelService           命中的模型服务
     * @param reportedData           上报属性编码到值的映射
     * @param postProcessingRequired 是否需要构造后置处理属性
     * @return 本次服务的属性映射结果
     */
    private PropertyMapping mapReportedProperties(ProductServiceParamVO modelService, Map<String, Object> reportedData, boolean postProcessingRequired) {

        PropertyMapping mapping = new PropertyMapping(modelService.getProperties().size(), postProcessingRequired);
        modelService.getProperties().stream()
            .filter(Objects::nonNull)
            .filter(property -> StrUtil.isNotBlank(property.getPropertyCode()))
            .forEach(property -> mapping.add(property, reportedData.get(property.getPropertyCode())));
        return mapping;
    }

    /**
     * 根据服务属性映射构造 TDS 表名、字段值和可选后置处理结果。
     *
     * @param reportedService 设备上报的服务数据
     * @param modelService    命中的模型服务
     * @param propertyMapping 已匹配的有效属性
     * @param context         设备写入上下文
     * @return 可加入批量写入计划的服务写入项
     */
    private PreparedServiceWrite buildPreparedServiceWrite(TopoDeviceDataReportParam.DeviceS.Services reportedService, ProductServiceParamVO modelService, PropertyMapping propertyMapping, DeviceWriteContext context) {
        DeviceCacheVO deviceCache = context.deviceCache();
        long rowTimestamp = DateUtils.nanosecondStampL();
        long eventTime = Optional.ofNullable(reportedService.getEventTime()).map(DateUtils::convertOrGenerateNanoseconds).orElse(rowTimestamp);
        List<Fields> schemaFields = new ArrayList<>(propertyMapping.businessFields().size() + 2);
        schemaFields.add(new Fields(TdsConstants.TS, rowTimestamp, TdDataTypeEnum.TIMESTAMP, null));
        schemaFields.add(new Fields(TdsConstants.EVENT_TIME, eventTime, TdDataTypeEnum.TIMESTAMP, null));
        schemaFields.addAll(propertyMapping.businessFields());

        String superTableName = ProductTdsNamer.superTableName(context.productTypeDesc(), deviceCache.getProductIdentification(), context.boundProductVersionNo(), reportedService.getServiceCode());
        String subTableName = TdsUtils.subTableName(superTableName, deviceCache.getDeviceIdentification());
        TableDTO tableDTO = new TableDTO();
        tableDTO.setSuperTableName(superTableName);
        tableDTO.setTableName(subTableName);
        tableDTO.setSchemaFieldValues(schemaFields);
        // USING/TAGS 对已有子表直接写、对子表缺失自动创建，确保整个批次只提交一次。
        tableDTO.setTagsFieldValues(Collections.singletonList(
            new Fields(
                TdsConstants.DEVICE_IDENTIFICATION,
                deviceCache.getDeviceIdentification(),
                TdDataTypeEnum.BINARY,
                64)));
        return new PreparedServiceWrite(
            tableDTO,
            buildServiceResult(modelService, propertyMapping));
    }

    /**
     * 在后置处理已启用时构造结构化服务结果。
     *
     * @param modelService    命中的模型服务
     * @param propertyMapping 已匹配的有效属性
     * @return 后置处理启用时返回服务结果，否则返回空且不构造结果对象
     */
    private Optional<ProductServiceResultVO> buildServiceResult(
        ProductServiceParamVO modelService,
        PropertyMapping propertyMapping) {

        if (!propertyMapping.postProcessingRequired()) {
            return Optional.empty();
        }
        ProductServiceResultVO serviceResult =
            BeanPlusUtil.toBeanIgnoreError(modelService, ProductServiceResultVO.class);
        serviceResult.setProperties(propertyMapping.propertyResults());
        return Optional.of(serviceResult);
    }

    /**
     * 将服务原始数据统一解析为属性映射。
     *
     * <p>原始数据已经是 {@link Map} 时直接复用，字符串或其他对象才进行 JSON 转换。</p>
     *
     * @param rawData 服务原始数据
     * @return 非空的属性映射，解析结果为空时返回空
     */
    @SuppressWarnings("unchecked")
    private Optional<Map<String, Object>> resolveServiceData(Object rawData) {
        Map<String, Object> reportedData;
        if (rawData instanceof Map<?, ?> dataMap) {
            reportedData = (Map<String, Object>) dataMap;
        } else {
            String jsonData = rawData instanceof CharSequence ? rawData.toString() : JSON.toJSONString(rawData);
            reportedData = StringUtils.jsonToMap(jsonData);
        }
        return Optional.ofNullable(reportedData).filter(data -> !data.isEmpty());
    }

    /**
     * 将已成功落库的设备结构化结果发布给后置处理器。
     *
     * @param pending 待发布的设备后置处理数据
     */
    private void publishPendingPostProcess(PendingPostProcess pending) {
        ProductResultVO productResultVO = BeanPlusUtil.toBeanIgnoreError(pending.productModel(), ProductResultVO.class);
        productResultVO.setServices(pending.serviceResults());
        fireDataReportPostProcessors(pending.deviceCache(), productResultVO, pending.boundProductVersionNo());
    }

    /**
     * 物模型匹配落库后触发后置处理器链(SPI)── 默认实现把结构化数据以 THING_MODEL 形态桥接出站。
     * 任一处理器异常只 warn 不阻断上报主链路;无处理器时直接返回。
     *
     * @param deviceCacheVO         设备缓存(身份)
     * @param productResultVO       物模型匹配后的结构化数据
     * @param boundProductVersionNo 设备绑定的产品发布版本号
     */
    private void fireDataReportPostProcessors(DeviceCacheVO deviceCacheVO, ProductResultVO productResultVO, String boundProductVersionNo) {
        // 无后置处理器 / 物模型未命中任何服务(结构化数据为空)时跳过,避免桥接近空的 THING_MODEL 事件造成下游噪声
        if (CollUtil.isEmpty(dataReportPostProcessors) || productResultVO == null || CollUtil.isEmpty(productResultVO.getServices())) {
            return;
        }
        DeviceDataReportContext ctx = DeviceDataReportContext.builder()
            .appId(deviceCacheVO.getAppId())
            .productIdentification(deviceCacheVO.getProductIdentification())
            .deviceIdentification(deviceCacheVO.getDeviceIdentification())
            .boundProductVersionNo(boundProductVersionNo)
            .ts(System.currentTimeMillis())
            .normalized(productResultVO)
            .build();
        dataReportPostProcessors.forEach(processor -> fireDataReportPostProcessor(processor, ctx, deviceCacheVO.getDeviceIdentification()));
    }

    /**
     * 安全执行单个设备数据后置处理器。
     *
     * <p>处理器自行判断是否支持当前上下文；任何处理器异常都被隔离，不能阻断设备数据主链路。</p>
     *
     * @param processor            后置处理器
     * @param context              设备数据上报上下文
     * @param deviceIdentification 设备标识，用于异常日志
     */
    private void fireDataReportPostProcessor(
        DeviceDataReportPostProcessor processor,
        DeviceDataReportContext context,
        String deviceIdentification) {

        try {
            if (processor.supports(context)) {
                processor.onReported(context);
            }
        } catch (Exception ex) {
            log.warn("[DataReportPostProcessor] {} failed (non-blocking) device={} err={}",
                processor.getClass().getSimpleName(), deviceIdentification, ex.getMessage());
        }
    }

    /**
     * 兜底版本号异步回写：设备 {@code boundProductVersionNo} 为空、本次从产品稳定版本或当前激活版本
     * 解析出兼容版本时，把它写回 {@code device.bound_product_version_no}，让后续上报稳定使用设备绑定版本。
     * 主线程 ContextUtil 快照传子线程保证 @DS 切库正确;{@link DeviceManager#fillBoundProductVersionIfBlank} 做 CAS
     * (仅 DB 当前值仍为 NULL 时写);写成功后 {@link LinkCacheDataHelper#deleteDeviceCacheVO} 失效缓存,
     * 下次 read-through 拉到新值;失败仅 warn 不抛,数据上报主路径不受影响。
     *
     * @param deviceIdentification 设备标识
     * @param version              兜底解析出的产品版本号
     */
    private void asyncBackfillBoundProductVersion(String deviceIdentification, String version) {
        if (StrUtil.isBlank(deviceIdentification) || StrUtil.isBlank(version)) {
            return;
        }
        Map<String, String> ctx = ContextUtil.getLocalMap();
        CompletableFuture.runAsync(() -> {
            try {
                ContextUtil.setLocalMap(ctx);
                int affected = deviceManager.fillBoundProductVersionIfBlank(deviceIdentification, version);
                if (affected > 0) {
                    linkCacheDataHelper.deleteDeviceCacheVO(deviceIdentification);
                    log.info("[boundProductVersionNo-backfill] ok device={} version={} affected={}", deviceIdentification, version, affected);
                } else {
                    log.debug("[boundProductVersionNo-backfill] skipped(已有版本或设备不存在) device={} version={}", deviceIdentification, version);
                }
            } catch (Exception ex) {
                log.warn("[boundProductVersionNo-backfill] failed device={} version={} cause={}", deviceIdentification, version, ex.getMessage());
            } finally {
                // common pool 线程复用,用完清租户上下文防泄漏
                ContextUtil.remove();
            }
        });
    }

    /**
     * 单个设备生成服务写入时复用的只读上下文。
     *
     * @param device                设备上报数据
     * @param deviceCache           设备缓存
     * @param boundProductVersionNo 设备绑定版本
     * @param productModel          对应版本的产品物模型
     * @param productTypeDesc       产品类型描述，用于生成 TDS 表名
     * @param modelServices         按服务编码建立的物模型服务索引
     */
    private record DeviceWriteContext(
        TopoDeviceDataReportParam.DeviceS device,
        DeviceCacheVO deviceCache,
        String boundProductVersionNo,
        ProductModelCacheVO productModel,
        String productTypeDesc,
        Map<String, ProductServiceParamVO> modelServices) {
    }


    /**
     * 单个有效服务生成的 TDS 写入和关联状态。
     *
     * @param tableWrite    TDS 表写入参数
     * @param serviceResult 可选的结构化后置处理结果
     */
    private record PreparedServiceWrite(
        TableDTO tableWrite,
        Optional<ProductServiceResultVO> serviceResult) {
    }

    /**
     * 单个服务的属性映射累加器。
     *
     * <p>在同一次属性扫描中同时收集 TDS 字段和可选桥接属性，避免两套结果分别遍历。</p>
     */
    private static final class PropertyMapping {

        private final List<Fields> businessFields;

        private final boolean postProcessingRequired;

        private final List<ProductPropertyResultVO> propertyResults;

        /**
         * 创建属性映射累加器。
         *
         * @param expectedSize           预期属性数量，用于预分配集合容量
         * @param postProcessingRequired 是否需要收集后置处理属性
         */
        private PropertyMapping(int expectedSize, boolean postProcessingRequired) {
            this.businessFields = new ArrayList<>(expectedSize);
            this.postProcessingRequired = postProcessingRequired;
            // 未启用后置处理时使用不可变空集合，主链路不会构造任何属性桥接对象。
            this.propertyResults =
                postProcessingRequired
                    ? new ArrayList<>(expectedSize)
                    : Collections.emptyList();
        }

        /**
         * 将非空上报值加入 TDS 字段，并按需生成后置处理属性。
         *
         * @param modelProperty 物模型属性定义
         * @param reportedValue 设备上报值，空值会被忽略
         */
        private void add(ProductPropertyParamVO modelProperty, Object reportedValue) {
            if (reportedValue == null) {
                return;
            }
            businessFields.add(new Fields(
                modelProperty.getPropertyCode(),
                reportedValue,
                TdDataTypeEnum.valueOfByDataType(modelProperty.getDatatype()),
                null));
            if (postProcessingRequired) {
                ProductPropertyResultVO propertyResult =
                    BeanPlusUtil.toBeanIgnoreError(
                        modelProperty, ProductPropertyResultVO.class);
                propertyResult.setPropertyValue(reportedValue);
                propertyResults.add(propertyResult);
            }
        }

        /**
         * 判断本次服务是否至少命中一个可写业务字段。
         *
         * @return 存在业务字段时返回 {@code true}
         */
        private boolean hasBusinessFields() {
            return !businessFields.isEmpty();
        }

        /**
         * 获取已匹配的 TDS 业务字段。
         *
         * @return TDS 业务字段列表
         */
        private List<Fields> businessFields() {
            return businessFields;
        }

        /**
         * 判断是否需要生成后置处理结果。
         *
         * @return 后置处理链已启用时返回 {@code true}
         */
        private boolean postProcessingRequired() {
            return postProcessingRequired;
        }

        /**
         * 获取已匹配的后置处理属性。
         *
         * @return 后置处理属性列表；未启用后置处理时为空列表
         */
        private List<ProductPropertyResultVO> propertyResults() {
            return propertyResults;
        }
    }

    /**
     * 一次设备数据上报对应的批量写入计划。
     *
     * <p>每条写入均携带自动建表标签；后置处理数据只在对应开关启用时收集。</p>
     */
    private static final class ReportWritePlan {

        private final boolean postProcessingRequired;

        private final List<TableDTO> tableWrites = new ArrayList<>();

        private final List<PendingPostProcess> pendingPostProcesses;

        /**
         * 创建批量写入计划。
         *
         * @param postProcessingRequired 是否需要收集后置处理结果
         */
        private ReportWritePlan(boolean postProcessingRequired) {
            this.postProcessingRequired = postProcessingRequired;
            this.pendingPostProcesses = postProcessingRequired ? new ArrayList<>() : Collections.emptyList();
        }

        /**
         * 加入 TDS 写入及其延迟自动建表信息。
         *
         * @param preparedWrite 单个服务准备完成的写入项
         */
        private void add(PreparedServiceWrite preparedWrite) {
            tableWrites.add(preparedWrite.tableWrite());
        }

        /**
         * 在后置处理启用且设备存在有效服务结果时加入待发布数据。
         *
         * @param context        设备写入上下文
         * @param serviceResults 本次设备上报命中的服务结果
         */
        private void addPostProcess(
            DeviceWriteContext context,
            List<ProductServiceResultVO> serviceResults) {

            if (postProcessingRequired && CollUtil.isNotEmpty(serviceResults)) {
                pendingPostProcesses.add(new PendingPostProcess(context.deviceCache(), context.boundProductVersionNo(), context.productModel(), serviceResults));
            }
        }

        /**
         * 判断当前批次是否没有可写数据。
         *
         * @return 没有 TDS 写入项时返回 {@code true}
         */
        private boolean isEmpty() {
            return tableWrites.isEmpty();
        }

        /**
         * 判断是否需要收集后置处理结果。
         *
         * @return 后置处理链已启用时返回 {@code true}
         */
        private boolean postProcessingRequired() {
            return postProcessingRequired;
        }

        /**
         * 获取当前批次的 TDS 写入列表。
         *
         * @return TDS 写入列表
         */
        private List<TableDTO> tableWrites() {
            return tableWrites;
        }

        /**
         * 获取 TDS 成功后需要触发的后置处理数据。
         *
         * @return 待发布的后置处理列表
         */
        private List<PendingPostProcess> pendingPostProcesses() {
            return pendingPostProcesses;
        }
    }

    /**
     * 单个设备在 TDS 成功后待发布的结构化数据。
     *
     * @param deviceCache           设备缓存
     * @param boundProductVersionNo 设备绑定版本
     * @param productModel          对应版本的产品物模型
     * @param serviceResults        本次上报命中的服务结果
     */
    private record PendingPostProcess(
        DeviceCacheVO deviceCache,
        String boundProductVersionNo,
        ProductModelCacheVO productModel,
        List<ProductServiceResultVO> serviceResults) {
    }
}
