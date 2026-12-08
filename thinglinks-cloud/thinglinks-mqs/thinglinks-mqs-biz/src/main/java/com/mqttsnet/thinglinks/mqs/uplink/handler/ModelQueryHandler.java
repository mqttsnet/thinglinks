package com.mqttsnet.thinglinks.mqs.uplink.handler;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.protocol.factory.ProtocolMessageAdapter;
import com.mqttsnet.basic.protocol.model.EncryptionDetailsDTO;
import com.mqttsnet.basic.protocol.model.ProtocolDataMessageDTO;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.common.constant.CommonIotConstants;
import com.mqttsnet.thinglinks.device.service.DeviceQueryService;
import com.mqttsnet.thinglinks.entity.uplink.source.UplinkMessageEventSource;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import com.mqttsnet.thinglinks.mqs.uplink.handler.factory.AbstractMessageHandler;
import com.mqttsnet.thinglinks.mqs.uplink.handler.support.ProductModelQueryAssembler;
import com.mqttsnet.thinglinks.productversion.entity.ProductVersion;
import com.mqttsnet.thinglinks.productversion.enumeration.ProductVersionStatusEnum;
import com.mqttsnet.thinglinks.productversion.service.ProductVersionQueryService;
import com.mqttsnet.thinglinks.protocol.enumeration.ProductModelQueryStatusEnum;
import com.mqttsnet.thinglinks.protocol.vo.param.ProductModelQueryParam;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelQueryResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 处理 model/query 主题 ── 设备按产品标识 + 版本序号拉取产品物模型完整定义。
 *
 * <p>放在 {@code model/} 而非 {@code topo/} 下:{@code topo/} 挂的是拓扑、密钥、时间同步、
 * OTA(functionType 1/2/4/5),而 functionType 3「物模型通信」这一族({@code datas}、
 * {@code command}、{@code commandResponse})全部不在 {@code topo/} 下,本 topic 与它们同族。
 *
 * <p>与 {@code topo/query} 的分工:后者返回设备档案,本 topic 只返回产品物模型,不含任何设备信息。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
public class ModelQueryHandler extends AbstractMessageHandler implements TopicHandler {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final String RESPONSE_TOPIC_SUFFIX = "/model/queryResponse";

    private final DeviceQueryService deviceQueryService;
    private final ProductVersionQueryService productVersionQueryService;
    private final ProductModelQueryAssembler productModelQueryAssembler;

    public ModelQueryHandler(LinkCacheDataHelper linkCacheDataHelper,
                             DeviceOpenInnerFacade deviceOpenInnerApi,
                             ProtocolMessageAdapter protocolMessageAdapter,
                             DeviceQueryService deviceQueryService,
                             ProductVersionQueryService productVersionQueryService,
                             ProductModelQueryAssembler productModelQueryAssembler) {
        super(linkCacheDataHelper, deviceOpenInnerApi, protocolMessageAdapter);
        this.deviceQueryService = deviceQueryService;
        this.productVersionQueryService = productVersionQueryService;
        this.productModelQueryAssembler = productModelQueryAssembler;
    }

    /**
     * 本处理器完整匹配的 topic 正则。
     *
     * @return model/query 主题正则
     */
    @Override
    public String topicPattern() {
        return "^/([^/]+)/devices/([^/]+)/model/query$";
    }

    /**
     * 处理 model/query 主题的上行消息。
     *
     * @param eventSource 上行消息事件源
     */
    @Override
    public void handle(UplinkMessageEventSource eventSource) {
        String topic = eventSource.getTopic();
        String qos = eventSource.getQos();
        String body = StrUtil.str(eventSource.getPayloadBytes(), StandardCharsets.UTF_8);
        log.info("Received MODEL_QUERY message: topic: {}, qos: {}, payload(body): {}", topic, qos, body);
        if (!protocolMessageAdapter.validateProtocolData(body)) {
            log.warn("The protocol format is incorrect");
            return;
        }
        Map<String, String> topicVariables = protocolMessageAdapter.extractVariables(topic);
        String version = topicVariables.get(CommonIotConstants.VERSION);
        String deviceId = topicVariables.get(CommonIotConstants.DEVICE_ID);

        DeviceCacheVO deviceCacheVO = resolveDeviceCache(eventSource, deviceId);
        if (deviceCacheVO == null) {
            log.warn("Device {} not found in cache", deviceId);
            return;
        }

        try {
            ProtocolDataMessageDTO protocolDataMessageDTO = protocolMessageAdapter.parseProtocolDataMessage(body);
            EncryptionDetailsDTO encryptionDetailsDTO = EncryptionDetailsDTO.builder()
                .signKey(deviceCacheVO.getSignKey())
                .encryptKey(deviceCacheVO.getEncryptKey())
                .encryptVector(deviceCacheVO.getEncryptVector())
                .cipherFlag(deviceCacheVO.getEncryptMethod())
                .build();
            String dataBody = protocolMessageAdapter.decryptMessage(body, encryptionDetailsDTO);

            ProductModelQueryParam queryParam = JSON.parseObject(dataBody, ProductModelQueryParam.class);
            String resultDataBody = processingTopicMessage(new ModelQueryContext(queryParam, deviceCacheVO));

            ProtocolDataMessageDTO handleResult =
                protocolMessageAdapter.buildResponse(protocolDataMessageDTO, resultDataBody, encryptionDetailsDTO);
            String responseTopicStr = generateResponseTopic(version, deviceId, RESPONSE_TOPIC_SUFFIX);
            String resultData = OBJECT_MAPPER.writeValueAsString(handleResult);

            sendMessage(responseTopicStr, qos, resultData, ContextUtil.getTenantIdStr(), deviceCacheVO);
        } catch (Exception e) {
            log.error("Failed to handle model query, deviceId={}", deviceId, e);
        }
    }

    /**
     * 解析目标产品与版本、做归属校验、取快照并装配响应。
     *
     * @param messageParam {@link ModelQueryContext}
     * @return 响应 dataBody 的 JSON 串
     * @throws Exception 入参类型不符时抛出
     */
    @Override
    protected String processingTopicMessage(Object messageParam) throws Exception {
        if (!(messageParam instanceof ModelQueryContext context)) {
            throw BizException.wrap("Invalid parameter type for model query");
        }
        ProductModelQueryParam param = context.param();
        DeviceCacheVO device = context.device();

        String productIdentification = StrUtil.blankToDefault(
            param == null ? null : param.getProductIdentification(), device.getProductIdentification());
        if (StrUtil.isBlank(productIdentification)) {
            log.warn("[model-query] product identification unresolved, deviceId={}", device.getDeviceIdentification());
            return JSON.toJSONString(ProductModelQueryResultVO.failure(
                ProductModelQueryStatusEnum.INVALID_PARAM, null, null));
        }

        // 归属校验放在版本解析之前:未授权的产品连"该产品存在与否"都不该被探测出来
        if (!isProductAccessible(device, productIdentification)) {
            log.warn("[model-query] forbidden, deviceId={} ownProduct={} requestedProduct={}",
                device.getDeviceIdentification(), device.getProductIdentification(), productIdentification);
            return JSON.toJSONString(ProductModelQueryResultVO.failure(
                ProductModelQueryStatusEnum.FORBIDDEN, productIdentification, null));
        }

        String versionNo = resolveVersionNo(param, device, productIdentification);
        if (StrUtil.isBlank(versionNo)) {
            log.warn("[model-query] version unresolved, deviceId={} productIdentification={}",
                device.getDeviceIdentification(), productIdentification);
            return JSON.toJSONString(ProductModelQueryResultVO.failure(
                ProductModelQueryStatusEnum.INVALID_PARAM, productIdentification, null));
        }

        if (isExplicitVersion(param) && isDraftVersion(productIdentification, versionNo)) {
            log.warn("[model-query] draft version refused, deviceId={} productIdentification={} versionNo={}",
                device.getDeviceIdentification(), productIdentification, versionNo);
            return JSON.toJSONString(ProductModelQueryResultVO.failure(
                ProductModelQueryStatusEnum.VERSION_NOT_PUBLISHED, productIdentification, versionNo));
        }

        Optional<ProductModelCacheVO> model = resolveProductModelByVersionNo(productIdentification, versionNo);
        if (model.isEmpty()) {
            log.warn("[model-query] snapshot not found productIdentification={} versionNo={} deviceId={}",
                productIdentification, versionNo, device.getDeviceIdentification());
            return JSON.toJSONString(ProductModelQueryResultVO.failure(
                ProductModelQueryStatusEnum.SNAPSHOT_NOT_FOUND, productIdentification, versionNo));
        }

        ProductModelQueryResultVO result = productModelQueryAssembler.assemble(
            param, productIdentification, versionNo, model.get(), isEncrypted(device));
        log.info("[model-query] resolved deviceId={} productIdentification={} versionNo={} serviceTotal={} hasMore={}",
            device.getDeviceIdentification(), productIdentification, versionNo,
            result.getServiceTotal(), result.getHasMore());
        return JSON.toJSONString(result);
    }

    /**
     * 请求是否显式带了版本号 ── 只有显式带的才需要校验版本状态。
     * 云侧自己推导出来的版本(设备绑定版本 / 产品兜底)天然可信,不必多跑一次 DB。
     */
    private boolean isExplicitVersion(ProductModelQueryParam param) {
        return param != null && StrUtil.isNotBlank(param.getVersionNo());
    }

    /**
     * 该版本是否是草稿 ── 草稿从未发布过,不能下发给设备。
     *
     * <p>只挡草稿,不挡"已回滚 / 已归档":设备可能仍绑在这些版本上(生产数据里确有设备绑在影子版本),
     * 一律要求"已发布"会把这些设备的物模型拉取直接打死。
     *
     * <p>必须查库而不是看物模型缓存:{@code ProductModelCacheVO} 上没有版本状态,而
     * {@code findByProductIdentificationAndVersionNo} 也不按状态过滤 ── 设备传上来的任意版本号
     * 若不在这里挡一道,草稿快照就会被拉走。
     *
     * @param productIdentification 产品标识
     * @param versionNo             版本序号
     * @return 是草稿返 true;版本查不到交给后续快照解析报"快照不存在"
     */
    private boolean isDraftVersion(String productIdentification, String versionNo) {
        return productVersionQueryService
            .findByProductIdentificationAndVersionNo(productIdentification, versionNo)
            .map(ProductVersion::getVersionStatus)
            .filter(status -> ProductVersionStatusEnum.DRAFT.getValue().equals(status))
            .isPresent();
    }

    /**
     * 归属校验 ── 请求的产品必须是发起设备自身的产品,或其名下某个子设备的产品。
     * 少了这一关,同租户内任意设备都能枚举任意产品的完整物模型定义。
     *
     * @param device                发起设备
     * @param productIdentification 请求的产品标识
     * @return 允许访问返 true
     */
    private boolean isProductAccessible(DeviceCacheVO device, String productIdentification) {
        if (productIdentification.equals(device.getProductIdentification())) {
            return true;
        }
        return deviceQueryService.existsSubDeviceUnderGateway(
            device.getDeviceIdentification(), productIdentification);
    }

    /**
     * 解析版本序号:显式传入 → 设备绑定版本(仅当查的是自己的产品)→ 产品维度兜底。
     *
     * <p>兜底口径与上行链路一致:灰度进行期取 {@code previousFullVersionNo} 这个稳定版,
     * 而不是 {@code activeVersionNo} 这个灰度版 ── 否则名单外设备会拿到尚未对其生效的新模型。
     *
     * @param param                 请求参数
     * @param device                发起设备
     * @param productIdentification 已校验通过的产品标识
     * @return 版本序号;全都解析不出返空
     */
    private String resolveVersionNo(ProductModelQueryParam param, DeviceCacheVO device,
                                    String productIdentification) {
        String versionNo = param == null ? null : param.getVersionNo();
        if (StrUtil.isNotBlank(versionNo)) {
            return versionNo;
        }
        if (productIdentification.equals(device.getProductIdentification())
            && StrUtil.isNotBlank(device.getBoundProductVersionNo())) {
            return device.getBoundProductVersionNo();
        }
        return linkCacheDataHelper.getProductCacheVO(productIdentification)
            .map(product -> StrUtil.blankToDefault(
                product.getPreviousFullVersionNo(), product.getActiveVersionNo()))
            .filter(StrUtil::isNotBlank)
            .orElse(null);
    }

    /**
     * 设备是否启用传输加密 ── 决定装配器按明文还是密文口径算体积预算。
     */
    private boolean isEncrypted(DeviceCacheVO device) {
        Integer encryptMethod = device.getEncryptMethod();
        return encryptMethod != null && encryptMethod != 0;
    }

    /**
     * 处理入参载体 ── 解析目标产品既要请求参数也要发起设备,基类的单参签名装不下。
     *
     * @param param  请求参数(设备可能传空体)
     * @param device 发起设备缓存
     */
    record ModelQueryContext(ProductModelQueryParam param, DeviceCacheVO device) {
    }
}
