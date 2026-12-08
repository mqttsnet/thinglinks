package com.mqttsnet.thinglinks.video.gb28181.transmit.request;

import cn.hutool.core.util.StrUtil;
import com.google.common.primitives.Bytes;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigCacheVO;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import gov.nist.javax.sip.address.SipUri;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import gov.nist.javax.sip.stack.SIPTransaction;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Document;
import org.dom4j.DocumentException;
import org.dom4j.Element;
import org.dom4j.io.SAXReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.ObjectUtils;
import org.slf4j.MDC;
import org.xml.sax.SAXException;

import javax.sip.InvalidArgumentException;
import javax.sip.PeerUnavailableException;
import javax.sip.RequestEvent;
import javax.sip.ServerTransaction;
import javax.sip.SipException;
import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.SipURI;
import javax.sip.header.ContentTypeHeader;
import javax.sip.header.ExpiresHeader;
import javax.sip.header.HeaderFactory;
import javax.sip.message.MessageFactory;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @description:处理接收IPCamera发来的SIP协议请求消息
 * @author: mqttsnet
 */
@Slf4j
public abstract class SIPRequestProcessorParent {

    private static final String DEFAULT_XML_CHARSET = "GB2312";
    private static final int XML_DECLARATION_SNIFF_BYTES = 128;
    private static final Pattern XML_ENCODING_PATTERN = Pattern.compile(
            "(?i)^(?:\\xEF\\xBB\\xBF)?[\\x00-\\x20]*<\\?xml\\s+[^>]*\\bencoding\\s*=\\s*(['\"])([^'\"]*)\\1");

    @Autowired
    private SIPSender sipSender;

    @Autowired
    private TenantSipConfigProvider tenantSipConfigProvider;

    @Autowired
    private SipLayer sipLayer;

    @Autowired
    private SipConfig sipConfig;

    public HeaderFactory getHeaderFactory() {
        try {
            return SipFactory.getInstance().createHeaderFactory();
        } catch (PeerUnavailableException e) {
            log.error("未处理的异常 ", e);
        }
        return null;
    }

    /** Captures the exact request-scoped SIP configuration before work leaves the listener thread. */
    protected TenantSipConfig resolveTenantSipConfig() {
        return tenantSipConfigProvider.resolve();
    }

    public MessageFactory getMessageFactory() {
        try {
            return SipFactory.getInstance().createMessageFactory();
        } catch (PeerUnavailableException e) {
            log.error("未处理的异常 ", e);
        }
        return null;
    }

    /***
     * 回复状态码
     * 100 trying
     * 200 OK
     * 400
     * 404
     */
    public SIPResponse responseAck(SIPRequest sipRequest, int statusCode) throws SipException, InvalidArgumentException, ParseException {
        return responseAck(sipRequest, statusCode, null);
    }

    public SIPResponse responseAck(SIPRequest sipRequest, int statusCode, String msg) throws SipException, InvalidArgumentException, ParseException {
        return responseAck(sipRequest, statusCode, msg, null);
    }

    public SIPResponse responseAck(SIPRequest sipRequest, int statusCode, String msg, ResponseAckExtraParam responseAckExtraParam) throws SipException, InvalidArgumentException, ParseException {
        if (sipRequest.getToHeader().getTag() == null) {
            sipRequest.getToHeader().setTag(SipUtils.getNewTag());
        }
        SIPResponse response = (SIPResponse) getMessageFactory().createResponse(statusCode, sipRequest);
        response.setStatusCode(statusCode);
        if (msg != null) {
            response.setReasonPhrase(msg);
        }

        if (responseAckExtraParam != null) {
            if (responseAckExtraParam.sipURI != null && sipRequest.getMethod().equals(Request.INVITE)) {
                log.debug("responseSdpAck SipURI: {}:{}", responseAckExtraParam.sipURI.getHost(), responseAckExtraParam.sipURI.getPort());
                Address concatAddress = SipFactory.getInstance().createAddressFactory().createAddress(
                        copyContactUri(responseAckExtraParam.sipURI));
                response.addHeader(SipFactory.getInstance().createHeaderFactory().createContactHeader(concatAddress));
            }
            if (responseAckExtraParam.contentTypeHeader != null) {
                response.setContent(responseAckExtraParam.content, responseAckExtraParam.contentTypeHeader);
            }

            if (sipRequest.getMethod().equals(Request.SUBSCRIBE)) {
                if (responseAckExtraParam.expires == -1) {
                    log.error("[参数不全] 2xx的SUBSCRIBE回复，必须设置Expires header");
                } else {
                    ExpiresHeader expiresHeader = SipFactory.getInstance().createHeaderFactory().createExpiresHeader(responseAckExtraParam.expires);
                    response.addHeader(expiresHeader);
                }
            }
        } else {
            if (sipRequest.getMethod().equals(Request.SUBSCRIBE)) {
                log.error("[参数不全] 2xx的SUBSCRIBE回复，必须设置Expires header");
            }
        }

        // 发送 response：必须按 JAIN-SIP 的事务状态来 ——
        //   - 如果 SIPRequest 已经被绑定 ServerTransaction（in-dialog 请求如 BYE / re-INVITE / SUBSCRIBE 等
        //     都会自动建 ServerTransaction），就走 tx.sendResponse；
        //   - 如果是无事务的 stateless 请求（很多 REGISTER / 首次 MESSAGE 实现里），才回退 provider.sendResponse。
        //
        // 不能固定走 sipSender.transmitRequest → provider.sendResponse 的 stateless 路径：
        // 对 BYE 这种已自动建 ServerTransaction 的请求，JAIN-SIP 会抛
        // "Transaction exists -- cannot send response statelessly"，结果设备一直收不到 200 OK，
        // 反复重发 BYE，本端事务/dialog 也一直处于半关状态。
        SIPTransaction sipTransaction = (SIPTransaction) sipRequest.getTransaction();
        if (sipTransaction instanceof ServerTransaction) {
            try {
                ((ServerTransaction) sipTransaction).sendResponse(response);
            } catch (SipException e) {
                // 走到这里通常是事务已经因为超时被 JAIN-SIP terminate 掉，再退回 stateless 兜底
                log.warn("[SIP响应] ServerTransaction 发送失败，回退 stateless; status={}, errorType={}",
                        statusCode, e.getClass().getName());
                sipSender.transmitRequest(sipRequest.getLocalAddress().getHostAddress(), response);
            }
        } else {
            sipSender.transmitRequest(sipRequest.getLocalAddress().getHostAddress(), response);
        }

        return response;
    }

    /**
     * 回复带sdp的200
     */
    public SIPResponse responseSdpAck(SIPRequest request, String sdp, VideoPlatformInfo videoPlatformInfo) throws SipException, InvalidArgumentException, ParseException {
        SipURI sipURI = resolveSdpResponseUri(request, videoPlatformInfo);
        return responseSdpAck(request, sdp, sipURI);
    }

    /** Platform fallback must advertise this lower platform's local SIP identity, never the superior endpoint. */
    protected SipURI resolveSdpResponseUri(SIPRequest request, VideoPlatformInfo videoPlatformInfo)
            throws SipException, ParseException {
        // A superior addresses the exposed channel in the INVITE Request-URI. That URI is not
        // our dialog Contact identity and must never be echoed, even when it carries a port.
        return buildLocalSdpResponseUri(
                videoPlatformInfo == null ? null : videoPlatformInfo.getDeviceGBId(),
                videoPlatformInfo == null ? null : videoPlatformInfo.getSipIp(),
                videoPlatformInfo == null ? null : videoPlatformInfo.getSipPort(),
                videoPlatformInfo == null ? null : videoPlatformInfo.getTransport());
    }

    /**
     * Replies with an SDP 200 response for device-side INVITE flows.
     * Platform-side cascade flows continue to use the {@link VideoPlatformInfo} overload.
     */
    public SIPResponse responseSdpAck(SIPRequest request, String sdp, TenantSipConfig tenantConfig)
            throws SipException, InvalidArgumentException, ParseException {
        return responseSdpAck(request, sdp, resolveSdpResponseUri(request, tenantConfig));
    }

    /** Resolves the tenant Contact fallback while preserving an explicitly addressed public URI. */
    protected SipURI resolveSdpResponseUri(SIPRequest request, TenantSipConfig tenantConfig)
            throws SipException, ParseException {
        if (request == null || !(request.getRequestURI() instanceof SipURI sipURI)) {
            throw BizException.wrap("SDP应答缺少有效SIP Request-URI");
        }
        if (sipURI.getPort() != -1) {
            return sipURI;
        }
        return buildLocalSdpResponseUri(
                tenantConfig == null ? null : tenantConfig.getSipId(),
                tenantConfig == null ? null : tenantConfig.getEffectiveHost(),
                tenantConfig == null ? null : tenantConfig.getPort(), null);
    }

    private SipURI buildLocalSdpResponseUri(String user, String host, Integer port,
                                            String transport)
            throws SipException, ParseException {
        if (StrUtil.isBlank(user) || StrUtil.isBlank(host)) {
            throw BizException.wrap("SDP应答缺少SIP身份或地址");
        }
        int effectivePort = port == null ? 5060 : port;
        if (effectivePort <= 0 || effectivePort > 65535) {
            throw BizException.wrap("SDP应答SIP端口无效: " + effectivePort);
        }
        SipURI resolved = SipFactory.getInstance().createAddressFactory()
                .createSipURI(user, stripIpv6Brackets(host));
        resolved.setPort(effectivePort);
        if (StrUtil.isNotBlank(transport)) {
            resolved.setTransportParam(transport.trim().toLowerCase(java.util.Locale.ROOT));
        }
        return resolved;
    }

    /** Creates a Contact URI without folding an IPv6 port into the host text. */
    protected SipURI copyContactUri(SipURI source)
            throws PeerUnavailableException, ParseException, InvalidArgumentException {
        if (source == null) {
            throw BizException.wrap("SDP应答缺少Contact SIP URI");
        }
        SipURI copy = SipFactory.getInstance().createAddressFactory()
                .createSipURI(source.getUser(), stripIpv6Brackets(source.getHost()));
        if (source.getPort() != -1) {
            copy.setPort(source.getPort());
        }
        if (StrUtil.isNotBlank(source.getTransportParam())) {
            copy.setTransportParam(source.getTransportParam());
        }
        return copy;
    }

    private String stripIpv6Brackets(String host) {
        String trimmed = host == null ? null : host.trim();
        if (trimmed != null && trimmed.length() > 1
                && trimmed.startsWith("[") && trimmed.endsWith("]")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private SIPResponse responseSdpAck(SIPRequest request, String sdp, SipURI sipURI)
            throws SipException, InvalidArgumentException, ParseException {
        ContentTypeHeader contentTypeHeader = SipFactory.getInstance().createHeaderFactory()
                .createContentTypeHeader("APPLICATION", "SDP");
        ResponseAckExtraParam responseAckExtraParam = new ResponseAckExtraParam();
        responseAckExtraParam.contentTypeHeader = contentTypeHeader;
        responseAckExtraParam.content = sdp;
        responseAckExtraParam.sipURI = sipURI;
        return responseAck(request, Response.OK, null, responseAckExtraParam);
    }

    /**
     * 回复带xml的200
     */
    public SIPResponse responseXmlAck(SIPRequest request, String xml, VideoPlatformInfo videoPlatformInfo, Integer expires) throws SipException, InvalidArgumentException, ParseException {
        ContentTypeHeader contentTypeHeader = SipFactory.getInstance().createHeaderFactory().createContentTypeHeader("Application", "MANSCDP+xml");

        SipURI sipURI = (SipURI) request.getRequestURI();
        if (sipURI.getPort() == -1) {
            sipURI = SipFactory.getInstance().createAddressFactory().createSipURI(videoPlatformInfo.getServerGBId(), videoPlatformInfo.getServerIp() + ":" + videoPlatformInfo.getServerPort());
        }
        ResponseAckExtraParam responseAckExtraParam = new ResponseAckExtraParam();
        responseAckExtraParam.contentTypeHeader = contentTypeHeader;
        responseAckExtraParam.content = xml;
        responseAckExtraParam.sipURI = sipURI;
        responseAckExtraParam.expires = expires;
        return responseAck(request, Response.OK, null, responseAckExtraParam);
    }

    public Element getRootElement(RequestEvent evt) throws DocumentException {
        return getRootElement(evt, sniffXmlCharset(evt));
    }

    /**
     * Parses inbound XML with the already-loaded device protocol configuration.
     * This overload deliberately performs no device or cache lookup.
     */
    public Element getRootElement(RequestEvent evt, VideoDeviceProtocolConfig protocolConfig)
            throws DocumentException {
        String charset = protocolConfig == null
                ? null : protocolConfig.inboundXmlCharsetOverrideOrNull();
        return charset == null ? getRootElement(evt) : getRootElement(evt, charset);
    }

    /**
     * 仅检查报文开头 128 字节内的 XML declaration 编码；支持 GB2312/UTF-8，
     * 空白、非法、未知或窗口外声明全部安全回落 GB2312。
     */
    private String sniffXmlCharset(RequestEvent evt) {
        byte[] rawContent = evt == null || evt.getRequest() == null
                ? null
                : evt.getRequest().getRawContent();
        if (rawContent == null || rawContent.length == 0) {
            return DEFAULT_XML_CHARSET;
        }
        int sniffLength = Math.min(rawContent.length, XML_DECLARATION_SNIFF_BYTES);
        String prefix = new String(rawContent, 0, sniffLength, StandardCharsets.ISO_8859_1);
        Matcher matcher = XML_ENCODING_PATTERN.matcher(prefix);
        if (!matcher.lookingAt()) {
            return DEFAULT_XML_CHARSET;
        }
        String declared = matcher.group(2);
        if (declared == null) {
            return DEFAULT_XML_CHARSET;
        }
        String normalized = declared.trim();
        if ("UTF-8".equalsIgnoreCase(normalized) || "UTF8".equalsIgnoreCase(normalized)) {
            return "UTF-8";
        }
        if ("GB2312".equalsIgnoreCase(normalized)) {
            return DEFAULT_XML_CHARSET;
        }
        return DEFAULT_XML_CHARSET;
    }

    public Element getRootElement(RequestEvent evt, String charset) throws DocumentException {

        byte[] rawContent = evt.getRequest().getRawContent();
        if (evt.getRequest().getContentLength().getContentLength() == 0
            || rawContent == null
            || rawContent.length == 0) {
            return null;
        }

        if (charset == null) {
            charset = DEFAULT_XML_CHARSET;
        }
        Charset selectedCharset = Charset.forName(charset);
        if (ObjectUtils.isEmpty(new String(rawContent, selectedCharset))) {
            return null;
        }
        SAXReader reader = secureSaxReader(charset);
        // 对海康出现的未转义字符做处理。
        String[] destStrArray = new String[]{"&lt;", "&gt;", "&amp;", "&apos;", "&quot;"};
        // 或许可扩展兼容其他字符
        char despChar = '&';
        byte destBye = (byte) despChar;
        List<Byte> result = new ArrayList<>();
        for (int i = 0; i < rawContent.length; i++) {
            if (rawContent[i] == destBye) {
                boolean resul = false;
                for (String destStr : destStrArray) {
                    if (i + destStr.length() <= rawContent.length) {
                        byte[] bytes = Arrays.copyOfRange(rawContent, i, i + destStr.length());
                        resul = resul || (Arrays.equals(bytes, destStr.getBytes(selectedCharset)));
                    }
                }
                if (resul) {
                    result.add(rawContent[i]);
                }
            } else {
                result.add(rawContent[i]);
            }
        }
        byte[] bytesResult = Bytes.toArray(result);

        Document xml;
        try {
            xml = reader.read(new ByteArrayInputStream(bytesResult));
        } catch (DocumentException e) {
            log.warn("[xml解析异常] contentLength={}, charset={}, error={}; 尝试兼容性处理",
                    bytesResult.length, selectedCharset,
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            String[] xmlLineArray = new String(bytesResult, selectedCharset).split("\\r?\\n");

            // 兼容海康的address字段带有<破换xml结构导致无法解析xml的问题
            StringBuilder stringBuilder = new StringBuilder();
            for (String s : xmlLineArray) {
                if (s.startsWith("<Address")) {
                    continue;
                }
                stringBuilder.append(s);
            }
            xml = reader.read(new ByteArrayInputStream(stringBuilder.toString().getBytes(selectedCharset)));
        }
        return xml.getRootElement();
    }

    /** 创建禁止 DTD 与外部实体的 SAXReader，避免外部 SIP XML 触发 XXE/SSRF。 */
    private SAXReader secureSaxReader(String charset) throws DocumentException {
        SAXReader reader = new SAXReader();
        reader.setEncoding(charset);
        try {
            reader.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            reader.setFeature("http://xml.org/sax/features/external-general-entities", false);
            reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        } catch (SAXException e) {
            throw new DocumentException("无法启用 XML 安全解析配置", e);
        }
        return reader;
    }

    /**
     * 从 SIP 请求中解析租户，通过 Redis 路由到租户，设置租户上下文和 SIP 配置。
     * <p>
     * 查找策略：
     * 1. Request-URI sipId → 查 Redis Hash（标准 GB28181: 设备 SIP服务器编号 = 平台 sipId）
     * 2. FROM header 设备编号 → 查 Redis Hash（兼容: 部分设备 SIP服务器编号填非标值）
     * 3. SIP 域匹配：设备编号前10位 = sipDomain
     * 4. 全局只有一个配置时直接命中
     */
    public void handlerTenantId(SIPRequest sipRequest) {
        clearPreviousSipIdentity();
        // 从 Request-URI 提取 SIP 服务器编号
        SipUri requestUri = (SipUri) sipRequest.getRequestLine().getUri();
        String requestSipId = requestUri.getAuthority().getUser();

        // 从 FROM header 提取设备编号
        String deviceIdentification = SipUtils.getUserIdFromFromHeader(sipRequest);

        // 1. Request-URI sipId 精确匹配
        TenantSipConfigCacheVO cacheVO = null;
        if (StrUtil.isNotBlank(requestSipId)) {
            cacheVO = tenantSipConfigProvider.resolveBySipId(requestSipId).orElse(null);
        }

        // 2. FROM header 设备编号查 Redis（设备编号可能与平台 sipId 在同一域）
        if (cacheVO == null && StrUtil.isNotBlank(deviceIdentification)) {
            cacheVO = tenantSipConfigProvider.resolveBySipId(deviceIdentification).orElse(null);
        }

        // 3+4. 回退: SIP 域匹配 / 单配置直接命中
        if (cacheVO == null) {
            cacheVO = tenantSipConfigProvider.resolveByFuzzyMatch(requestSipId, deviceIdentification).orElse(null);
        }

        if (cacheVO == null) {
            throw new BizException("未找到租户配置 [requestSipId=" + requestSipId
                    + ", device=" + deviceIdentification + "]，请检查 SIP 配置和设备端配置");
        }
        if (cacheVO.getTenantId() == null || cacheVO.getTenantId() <= 0) {
            // 路由只认 tenantId：它决定切到哪个租户库。组织标识随缓存原样携带、只用于写入审计，
            // 内置超管的组织标识本身就是 0，按正数要求会把它的设备挡在注册之外。
            throw new BizException("SIP 租户路由缓存缺少 tenantId，请刷新 SIP 配置缓存");
        }

        // 校验：设备发往的 requestSipId（= 设备配置里写的"平台 SIP ID"）必须和 video_sip_config.sip_id 一致。
        // 不一致的常见诱因：用户把"设备 SIP 编号"误填到了平台 SIP 配置的 sip_id 字段。
        // 这会让出站 INVITE 的 From URI 用户名等于设备自己的国标编号，设备 200 OK 后立即 BYE 拆 dialog。
        if (StrUtil.isNotBlank(requestSipId) && !requestSipId.equals(cacheVO.getSipId())) {
            log.warn("[平台 SIP ID 不一致] 设备 {} 发往 requestSipId={}, 但 video_sip_config.sip_id={}。"
                            + "出站 INVITE 的 From URI 用户名将使用 {}，设备很可能拒绝（200 OK 后立即 BYE）。"
                            + "请在『流媒体 / 平台 SIP 配置』里把 sip_id 改成 {}（与设备端配置的'平台 SIP 编号'一致）。",
                    deviceIdentification, requestSipId, cacheVO.getSipId(),
                    cacheVO.getSipId(), requestSipId);
        }

        // 校验：设备编号不能与平台 SIP 服务器编号相同。
        // 摄像头出厂默认会把"SIP 服务器编号"和"设备编号"都设成同一个 20 位国标编号（如大华 IPC 默认 44010200492000000001），
        // 用户没改就直接接入，会导致出站 INVITE 的 From URI 用户名 = 设备自己的 deviceId，设备 SIP 栈视为"自己给自己"
        // 拒绝 dialog（200 OK 后立即 BYE，前端无限转圈）。这里在 SIP 入站路由阶段就提示，方便排障。
        if (StrUtil.isNotBlank(deviceIdentification) && deviceIdentification.equals(cacheVO.getSipId())) {
            log.error("[配置冲突] 设备编号 {} 与平台「SIP 服务器编号」相同。GB28181 不允许这种配置，"
                            + "设备会在 INVITE 200 OK 后立即 BYE，前端表现为一直转圈。"
                            + "请进入设备 GB28181 配置页面，把「设备编号」改成与「SIP 服务器编号」不同的 20 位国标编号。",
                    deviceIdentification);
        }

        // 设置租户上下文 + ThreadLocal 缓存
        ContextUtil.setTenantId(String.valueOf(cacheVO.getTenantId()));
        ContextUtil.setCurrentCompanyId(cacheVO.getCreatedOrgId());
        ContextUtil.setCurrentDeptId(cacheVO.getCreatedOrgId());
        TenantSipConfigHolder.set(TenantSipConfig.of(cacheVO,
                sipConfig.resolvePublicHost(sipLayer.getMonitorIp()),
                sipConfig.resolvePublicPort()));
        log.info("[租户路由] requestSipId={}, device={}, 命中sipId={}, tenantId={}",
                requestSipId, deviceIdentification, cacheVO.getSipId(), cacheVO.getTenantId());
    }

    /** Clears only reusable-thread SIP identity keys while preserving the trace id created for this request. */
    private void clearPreviousSipIdentity() {
        List.of(
                ContextConstants.TENANT_ID_HEADER,
                ContextConstants.TENANT_BASE_POOL_NAME_HEADER,
                ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER,
                ContextConstants.CURRENT_COMPANY_ID_HEADER,
                ContextConstants.CURRENT_TOP_COMPANY_ID_HEADER,
                ContextConstants.CURRENT_DEPT_ID_HEADER
        ).forEach(key -> {
            ContextUtil.getLocalMap().remove(key);
            MDC.remove(key);
        });
        TenantSipConfigHolder.remove();
    }

    class ResponseAckExtraParam {
        String content;
        ContentTypeHeader contentTypeHeader;
        SipURI sipURI;
        int expires = -1;
    }


}
