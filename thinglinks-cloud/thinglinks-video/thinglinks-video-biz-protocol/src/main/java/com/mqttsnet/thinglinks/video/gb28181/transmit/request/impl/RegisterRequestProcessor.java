package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.dto.common.RemoteAddressInfo;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SipTransactionInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.GbSipDate;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceRoleEnum;
import com.mqttsnet.thinglinks.video.enumeration.device.TransportProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipCommandTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.auth.DigestServerAuthenticationHelper;
import com.mqttsnet.thinglinks.video.utils.IpWhitelistMatcher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import gov.nist.javax.sip.address.AddressImpl;
import gov.nist.javax.sip.address.SipUri;
import gov.nist.javax.sip.header.SIPDateHeader;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.InvalidArgumentException;
import javax.sip.header.AuthorizationHeader;
import javax.sip.header.ContactHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ViaHeader;
import javax.sip.header.Header;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.util.Calendar;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;

/**
 * SIP命令类型： REGISTER请求
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class RegisterRequestProcessor extends SIPRequestProcessorParent implements InitializingBean, ISIPRequestProcessor {

    public final String method = SipCommandTypeEnum.REGISTER.getValue();

    @Autowired
    private SIPProcessorObserver sipProcessorObserver;

    @Autowired
    private VideoDeviceService videoDeviceService;

    @Autowired
    private SIPSender sipSender;

    @Autowired
    private UserSetting userSetting;

    @Autowired
    private SipEventPublisher sipEventPublisher;

    @Autowired
    private InviteSessionService inviteSessionService;

    @Autowired
    private VideoMediaServerService videoMediaServerService;

    @Override
    public void afterPropertiesSet() {
        // 添加消息处理的订阅
        sipProcessorObserver.addRequestProcessor(method, this);
    }

    /**
     * 收到注册请求 处理
     */
    @Override
    public void process(RequestEvent evt) {
        // 走 ContextUtil：同时写入 ThreadLocal 与 MDC，链路 id 才能随出站调用透传
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
        SIPRequest request = (SIPRequest) evt.getRequest();
        String fromUser = SipUtils.getUserIdFromFromHeader(request);
        String callId = request.getCallIdHeader() == null
                ? "?" : request.getCallIdHeader().getCallId();
        String cseq = request.getCSeqHeader() == null
                ? "?" : String.valueOf(request.getCSeqHeader().getSeqNumber());
        // REGISTER can carry Digest Authorization/Proxy-Authorization. Never
        // serialize the complete request or headers at any log level.
        log.info("接收到设备[{}]消息: from={}, callId={}, cseq={}",
                method, fromUser, callId, cseq);
        handlerTenantId(request);
        Response response = null;
        final boolean registerFlag = request.getExpires().getExpires() != 0;
        final String deviceIdentification = extractDeviceIdentification(request);
        final RemoteAddressInfo remoteAddressInfo = getRemoteAddressInfo(request);

        try {
            logProcessingStart(registerFlag, deviceIdentification, remoteAddressInfo);

            // 白名单不通过直接回 403，不进入建档/鉴权流程
            if (!isRegisterSourceAllowed(request, deviceIdentification)) {
                responseAck(request, Response.FORBIDDEN);
                return;
            }

            //处理设备注册
            processDeviceRegistration(request, response, registerFlag, deviceIdentification, remoteAddressInfo);
        } catch (BizException bizException) {
            log.info("处理SIP请求时发生业务异常: {}", request.getRequestURI(), bizException);
        } catch (SipException | InvalidArgumentException | NoSuchAlgorithmException | ParseException e) {
            log.warn("处理SIP请求时发生系统异常: {}", request.getRequestURI(), e);
        }
    }


    /**
     * 注册来源是否在 SIP 配置的 IP 白名单内。白名单留空表示不启用。
     * <p>
     * 只认真实报文来源地址：{@code Via} 的 received/rport 取决于对端与中间设备怎么填，
     * 作为安全控制的判据不够硬；{@code sipUseSourceIpAsRemoteAddress} 关闭时业务侧沿用 Via
     * 是为了适配 NAT，与这里的准入判定是两回事。
     */
    private boolean isRegisterSourceAllowed(SIPRequest request, String deviceIdentification) {
        TenantSipConfig sipConfig = TenantSipConfigHolder.get();
        String whitelist = sipConfig == null ? null : sipConfig.getIpWhitelist();
        if (StrUtil.isBlank(whitelist)) {
            return true;
        }
        String sourceIp = request.getPeerPacketSourceAddress() == null
                ? null : request.getPeerPacketSourceAddress().getHostAddress();
        if (IpWhitelistMatcher.allows(whitelist, sourceIp)) {
            return true;
        }
        log.warn("[SIP白名单] 拒绝注册: device={}, sourceIp={}, sipId={}",
                deviceIdentification, sourceIp, sipConfig.getSipId());
        return false;
    }

    /**
     * 从请求中提取设备标识
     *
     * @param request SIP请求对象
     * @return 设备唯一标识
     */
    private String extractDeviceIdentification(SIPRequest request) {
        FromHeader fromHeader = (FromHeader) request.getHeader(FromHeader.NAME);
        AddressImpl address = (AddressImpl) fromHeader.getAddress();
        SipUri uri = (SipUri) address.getURI();
        return uri.getUser();
    }

    /**
     * 获取远程地址信息
     *
     * @param request SIP请求对象
     * @return 远程地址信息对象
     */
    private RemoteAddressInfo getRemoteAddressInfo(SIPRequest request) {
        return SipUtils.getRemoteAddressFromRequest(request, userSetting.getSipUseSourceIpAsRemoteAddress());
    }

    /**
     * 记录处理开始日志
     *
     * @param registerFlag 注册标志
     * @param deviceIdentification     设备ID
     * @param addressInfo  地址信息
     */
    private void logProcessingStart(boolean registerFlag, String deviceIdentification, RemoteAddressInfo addressInfo) {
        String action = registerFlag ? "注册" : "注销";
        log.info("[设备{}请求] 设备: {}, 地址: {}:{}", action, deviceIdentification, addressInfo.getHost(), addressInfo.getPort());
    }

    /**
     * 处理设备注册核心逻辑
     *
     * @param request              SIP请求对象
     * @param response             SIP响应对象
     * @param registerFlag         注册标志
     * @param deviceIdentification 设备ID
     * @param addressInfo          地址信息
     */
    private void processDeviceRegistration(SIPRequest request, Response response, boolean registerFlag,
                                           String deviceIdentification, RemoteAddressInfo addressInfo)
            throws ParseException, NoSuchAlgorithmException, SipException, InvalidArgumentException {

        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (Objects.nonNull(device)) {
            // 设备已存在场景的处理
            handleExistingDevice(request, response, registerFlag, device, addressInfo);
        } else if (isAutoRegisterAllowed(deviceIdentification, registerFlag)) {
            // 新设备注册场景处理
            handleNewDeviceRegistration(request, response, registerFlag, deviceIdentification, addressInfo);
        } else {
            responseAck(request, Response.FORBIDDEN, "auto register disabled");
        }
    }

    /**
     * 处理新设备自动注册逻辑
     *
     * @param request              SIP请求对象
     * @param response             SIP响应对象
     * @param registerFlag         注册标志(true表示注册，false表示注销)
     * @param deviceIdentification 设备唯一标识
     * @param addressInfo          网络地址信息
     */
    private void handleNewDeviceRegistration(SIPRequest request,
                                             Response response,
                                             boolean registerFlag,
                                             String deviceIdentification,
                                             RemoteAddressInfo addressInfo) throws ParseException, SipException, NoSuchAlgorithmException {
        VideoDeviceResultVO newDevice = buildNewDevice(request, deviceIdentification, addressInfo);

        // 注销逻辑
        if (!registerFlag) {
            handleNewDeviceLogout(newDevice);
        } else {
            // 注册逻辑
            // 进行密码验证
            verifyDevicePassword(request, response, newDevice);
            // 保存设备信息
            VideoDeviceSaveVO saveVO = BeanPlusUtil.toBeanIgnoreError(newDevice, VideoDeviceSaveVO.class);
            videoDeviceService.saveDeviceInfo(saveVO);

            // 写入 SIP 层注册特征（User-Agent / Contact）到 protocol_config，便于后续厂商识别 & 排障
            patchSipProtocolConfig(deviceIdentification, request);

            // 构建成功响应体，并回复给设备
            response = buildSuccessResponse(request);
            sipSender.transmitRequest(request.getLocalAddress().getHostAddress(), response);
            SipTransactionInfo sipTransactionInfo = new SipTransactionInfo((SIPResponse) response);
            sipEventPublisher.deviceInfoOnlineEventPublish(newDevice, sipTransactionInfo);
            // 新注册设备也发一次心跳事件，初始化 lastKeepaliveTime
            sipEventPublisher.deviceKeepaliveEventPublish(deviceIdentification, "REGISTER");
        }
    }

    /**
     * 从 REGISTER 请求头提取 User-Agent / Contact，按需 merge 到设备 {@code protocol_config}。
     * <p>
     * 字段语义：
     * <ul>
     *   <li>{@code sipUserAgent} - 设备厂商/固件特征串，可用于 DeviceAdapterFactory 指纹识别</li>
     *   <li>{@code sipContact} - 设备回调地址原文（含传输参数）</li>
     * </ul>
     * 本方法吞异常，失败不影响注册主流程。
     */
    private void patchSipProtocolConfig(String deviceIdentification, SIPRequest request) {
        try {
            String userAgent = extractHeaderValue(request, "User-Agent");
            String contact = extractHeaderValue(request, ContactHeader.NAME);
            if (StrUtil.isAllBlank(userAgent, contact)) {
                return;
            }
            VideoDeviceProtocolConfig patch = VideoDeviceProtocolConfig.builder()
                    .sipUserAgent(userAgent)
                    .sipContact(contact)
                    .build();
            videoDeviceService.patchProtocolConfig(deviceIdentification, patch);
        } catch (Exception e) {
            log.warn("[REGISTER] 写入 protocol_config 失败 deviceIdentification={} error={}",
                    deviceIdentification, e.getMessage());
        }
    }

    /** 读取 SIP 头 value 部分（去掉 "HeaderName:" 前缀），头缺失或 value 为空返回 null。 */
    private static String extractHeaderValue(SIPRequest request, String headerName) {
        Header header = request.getHeader(headerName);
        // JAIN-SIP 部分 Header 的 equals(null) 实现会 NPE，Hutool ObjectUtil.isNull 会触发 equals，故此处用 == null
        if (header == null) {
            return null;
        }
        // SIP 头 toString 形如 "User-Agent: SIP UAS V3.x"，用 StrUtil.subAfter 切掉第一个冒号前的部分
        String value = StrUtil.trimToNull(StrUtil.subAfter(header.toString(), ':', false));
        return value != null ? value : StrUtil.trimToNull(header.toString());
    }

    /**
     * 构建新设备实体
     */
    private VideoDeviceResultVO buildNewDevice(SIPRequest request,
                                                    String deviceIdentification,
                                                    RemoteAddressInfo addressInfo) {
        return VideoDeviceResultVO.builder()
                .accessProtocol("GB28181")
                // 自动建档出来的一律是设备。平台只能由管理员预先登记，不存在"注册着注册着变成平台"。
                .deviceRole(DeviceRoleEnum.DEVICE.getValue())
                .onlineStatus(true)
                .deviceName(deviceIdentification)
                .authSecret(TenantSipConfigHolder.get().getPassword())
                .mediaIdentification(videoMediaServerService.resolveBindingMediaIdentification())
                .deviceIdentification(deviceIdentification)
                .host(addressInfo.getHost())
                .port(addressInfo.getPort())
                .accessEndpoint(addressInfo.getHost() + StrPool.COLON + addressInfo.getPort())
                .localHost(request.getLocalAddress().getHostAddress())
                .transport(extractTransportProtocol(request).getValue())
                .expires(request.getExpires().getExpires())
                .registerTime(DateUtil.now())
                // 心跳节奏与收流方式是平台侧策略，设备端不会通过 REGISTER 报上来。
                // 建档时就写实，用户不必再逐台手填，心跳超时判定也不必落到硬编码兜底。
                .keepaliveInterval(VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS)
                .keepaliveTimeoutCount(VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT)
                .streamMode(VideoDeviceDefaults.STREAM_MODE)
                .build();
    }

    /**
     * 处理已存在设备注销逻辑
     *
     * @param device 设备信息对象
     */
    /**
     * 判定本次 REGISTER 是否要作废该设备名下的旧 INVITE 会话，返回关闭原因；不需要清理时返回 null。
     *
     * <p>只有"设备真正重连"才清：此前离线说明它重启或掉线过，地址变更说明它换了落点 ——
     * 两种情况下设备自己都已经没有任何对话状态，平台留着的会话是死的。
     *
     * <p>周期性的注册刷新（仍在线且地址未变）绝不能走这条路径：那会把正在播放的流打断，
     * 表现为画面每隔一个注册周期就黑一次。
     *
     * <p>包级可见是为了让同包单测能直接覆盖这个判定，不必构造整套 SIP 栈对象。
     */
    static String staleSessionCloseReason(boolean wasOffline, boolean contactChanged) {
        if (wasOffline) {
            return "设备重新上线";
        }
        if (contactChanged) {
            return "设备地址变更";
        }
        return null;
    }

    private void handleExistingDeviceLogout(VideoDeviceResultVO device) {
        try {
            // 注销只翻转 onlineStatus + registerTime，其他字段保留 DB 原值，避免覆盖用户 UI 维护配置；按 id 更新。
            VideoDeviceUpdateVO updateVO = new VideoDeviceUpdateVO();
            updateVO.setId(device.getId());
            updateVO.setRegisterTime(DateUtil.now());
            videoDeviceService.updateDeviceInfo(updateVO);
            // 在线状态单独走 HLC CAS:注销与心跳可能前后脚到达,由事件时钟而非写库顺序定序。
            videoDeviceService.updateDeviceLiveness(
                    device.getDeviceIdentification(), null, false, VideoStatusEventClock.next());
            device.setOnlineStatus(false);
            sipEventPublisher.deviceInfoOfflineEventPublish(device);
            log.info("设备注销完成: {}", device.getDeviceIdentification());
        } catch (Exception e) {
            log.error("设备注销过程中发生异常: {}", device.getDeviceIdentification(), e);
            throw new BizException("设备注销处理失败");
        }
    }

    /**
     * 处理新设备立即注销情况（注册请求中Expires=0）
     */
    private void handleNewDeviceLogout(VideoDeviceResultVO device) {
        log.warn("收到新设备的立即注销请求: {}", device.getDeviceIdentification());
        device.setOnlineStatus(false);
        device.setRegisterTime(DateUtil.now());
        // 保存设备信息
        VideoDeviceSaveVO saveVO = BeanPlusUtil.toBeanIgnoreError(device, VideoDeviceSaveVO.class);
        videoDeviceService.saveDeviceInfo(saveVO);
        sipEventPublisher.deviceInfoOfflineEventPublish(device);
    }


    /**
     * 处理已存在设备的注册/注销
     *
     * @param request      请求
     * @param response     响应
     * @param registerFlag 注册标识(true:注册, false:注销)
     * @param device       设备信息
     * @param addressInfo  远程地址信息
     * @throws ParseException 异常
     * @throws SipException   Sip异常
     */
    private void handleExistingDevice(SIPRequest request, Response response, boolean registerFlag,
                                      @NonNull VideoDeviceResultVO device, RemoteAddressInfo addressInfo) throws ParseException, SipException, NoSuchAlgorithmException {

        // 注册
        if (registerFlag) {
            // 进行密码验证
            verifyDevicePassword(request, response, device);
            // 必须在 fullUpdateDeviceInfo 覆盖之前比对：设备可能只是换了地址
            // （NAT 映射重建、网络切换、换网段），其余状态一切照旧。
            boolean contactChanged = contactChanged(device, request, addressInfo);
            // 老设备建档时可能还没有这些默认值，补齐同样要落库。
            boolean defaultsFilled = applyRuntimeDefaults(device);
            fullUpdateDeviceInfo(device, request, addressInfo);
            handleExistingDeviceLogin(request, response, device, contactChanged || defaultsFilled);
        } else {
            // 注销
            handleExistingDeviceLogout(device);
        }
    }


    private void handleExistingDeviceLogin(SIPRequest request, Response response, VideoDeviceResultVO device,
                                           boolean contactChanged) throws ParseException, SipException {
        final boolean wasOffline = !Boolean.TRUE.equals(device.getOnlineStatus());
        device.setOnlineStatus(true);
        device.setRegisterTime(DateUtil.now());
        // 构建成功响应体，并回复给设备
        response = buildSuccessResponse(request);
        sipSender.transmitRequest(request.getLocalAddress().getHostAddress(), response);
        SipTransactionInfo sipTransactionInfo = new SipTransactionInfo((SIPResponse) response);
        log.info("设备：{}, 注册成功", device.getDeviceIdentification());

        // REGISTER 成功本身就是"设备在线"事件,与下面是否需要同步 catalog 无关,无条件落库。
        // 走 HLC CAS,与心跳/注销在同一条事件时间线上定序。
        videoDeviceService.updateDeviceLiveness(
                device.getDeviceIdentification(), null, true, VideoStatusEventClock.next());

        // 设备真正重连(此前离线)或换了地址时,它自己已经没有任何 INVITE 对话状态,
        // 平台侧留着的会话全是死的:既占着 RTP 端口和 SSRC 不放,又会让下一次点播
        // 命中"通道已在播放中"直接返回旧流地址,永远不再发 INVITE ——
        // 现象就是设备重启后第一次点播必然转圈,要手动停一次才能播。
        // 周期性的注册刷新(wasOffline=false 且地址未变)不能走这里,否则会把正在播的流打断。
        String staleSessionReason = staleSessionCloseReason(wasOffline, contactChanged);
        if (staleSessionReason != null) {
            try {
                inviteSessionService.closeAllSessions(
                        device.getDeviceIdentification(), staleSessionReason);
            } catch (Exception e) {
                log.warn("设备重连清理旧会话失败（不阻断注册）: device={}, error={}",
                        device.getDeviceIdentification(), e.getMessage());
            }
        }

        // 触发完整上线流程（updateDeviceInfo + 上线事件 → DeviceInfo / Catalog 自动查询）的条件：
        //   1. wasOffline：常规的离线→在线翻转
        //   2. needFirstTimeSync：之前从未成功同步过 catalog / deviceinfo（例如 video-server 重启后
        //      老设备 REGISTER 上来时 wasOffline=false，但 protocol_config 里 CatalogSyncTime 为 null，
        //      通道表也是空的 —— 必须补一次，否则永远拿不到通道数据）
        final boolean needFirstTimeSync = needFirstTimeSync(device);
        //   3. contactChanged：设备在线且已同步过，只是换了地址。这一次必须落库，
        //      否则平台继续用旧地址下发 INVITE / 查询，命令全部发不到设备。
        if (wasOffline || needFirstTimeSync || contactChanged) {
            // 仅写 REGISTER 真正带过来 / 服务端自身决定的字段，其他用户 UI 维护字段保留 DB 原值；按 id 更新。
            VideoDeviceUpdateVO updateVO = new VideoDeviceUpdateVO();
            updateVO.setId(device.getId());
            updateVO.setRegisterTime(device.getRegisterTime());
            updateVO.setHost(device.getHost());
            updateVO.setPort(device.getPort());
            updateVO.setAccessEndpoint(device.getAccessEndpoint());
            updateVO.setLocalHost(device.getLocalHost());
            updateVO.setTransport(device.getTransport());
            updateVO.setExpires(device.getExpires());
            updateVO.setKeepaliveInterval(device.getKeepaliveInterval());
            updateVO.setKeepaliveTimeoutCount(device.getKeepaliveTimeoutCount());
            updateVO.setStreamMode(device.getStreamMode());
            videoDeviceService.updateDeviceInfo(updateVO);
            // 仅地址变化时只落库，不再走一次上线流程：目录已经同步过，重复查询没有意义。
            if (wasOffline || needFirstTimeSync) {
                sipEventPublisher.deviceInfoOnlineEventPublish(device, sipTransactionInfo);
                if (!wasOffline) {
                    log.info("[首次同步补偿] 设备: {} 之前在线但未同步过 catalog/deviceInfo，触发一次上线事件",
                            device.getDeviceIdentification());
                }
            } else {
                log.info("[联系方式更新] 设备: {} 注册地址变为 {}:{}，已落库",
                        device.getDeviceIdentification(), device.getHost(), device.getPort());
            }
        }

        // protocol_config 每次 REGISTER 都 patch（不受 wasOffline 限制）：
        //   - 服务重启后老设备首次 REGISTER 时，DB onlineStatus 往往是上次的 true，
        //     wasOffline 为 false，若只在状态翻转时 patch 就会丢掉这一次写入机会
        //   - patchProtocolConfig 内部是 merge，字段无变化时 update 一次的代价可以接受
        //   - User-Agent / Contact 设备重启或固件升级后可能换值，每次 REGISTER 都对齐最新
        patchSipProtocolConfig(device.getDeviceIdentification(), request);

        // 每次 REGISTER 都发心跳事件（不论之前在线/离线），刷新 lastKeepaliveTime
        sipEventPublisher.deviceKeepaliveEventPublish(device.getDeviceIdentification(), "REGISTER");
    }

    /**
     * 判断设备是否需要一次首次同步（DeviceInfo + Catalog）。
     * <p>只以 {@code protocol_config.catalogSyncTime} 缺失或空白作为未成功同步的哨兵。
     * 合法的零通道快照同样会写入该时间，不能再用 channelCount=0 触发重复查询。
     */
    private boolean needFirstTimeSync(VideoDeviceResultVO device) {
        if (device == null) {
            return false;
        }
        var cfg = device.getProtocolConfig();
        return cfg == null || StrUtil.isBlank(cfg.getCatalogSyncTime());
    }


    /**
     * 未登记的编号能不能自动建档。
     * <p>
     * 默认允许。租户在 SIP 配置里关掉之后，没进过台账的编号一律拒绝——
     * 这是挡住"拿租户共享口令注册成一台设备、再灌一整个目录"的那道闸门：身份判定挡不住它
     * （REGISTER 报文里没有任何字段能证明对端是什么），只能靠台账。
     * <p>注销请求（Expires=0）不受此限：对方本来就要走，拒绝它没有意义，还会让对端一直重试。
     */
    private boolean isAutoRegisterAllowed(String deviceIdentification, boolean registerFlag) {
        if (!registerFlag) {
            return true;
        }
        TenantSipConfig sipConfig = TenantSipConfigHolder.get();
        if (sipConfig == null || sipConfig.allowsDeviceAutoRegister()) {
            return true;
        }
        log.warn("[注册拒绝] 该 SIP 配置已关闭设备自动建档，编号 {} 不在设备台账里。"
                        + "若这是一个下级平台，请先在下级平台管理里登记该编号并设置独立口令。",
                deviceIdentification);
        return false;
    }

    /**
     * 取本次注册要校验的口令。
     * <p>
     * 设备沿用原有取值：自己的 {@code authSecret} 优先，没有就回落租户共享口令。
     * <p>
     * <b>下级平台不回落。</b>共享口令一旦泄漏，对设备而言是"多接一台摄像机"，对平台而言是
     * "多接一整个平台"——对方能把上千个通道灌进本平台的目录。所以登记成平台却没设独立口令时，
     * 直接拒绝注册并说清原因，而不是悄悄用共享口令放行。
     * <p>包级可见是为了让同包单测直接覆盖这条分支，不必构造整套 SIP 栈对象。
     */
    static String resolveRegisterPassword(VideoDeviceResultVO device, TenantSipConfig tenantConfig) {
        String ownSecret = device == null ? null : device.getAuthSecret();
        if (device != null && DeviceRoleEnum.isPlatform(device.getDeviceRole())) {
            if (StrUtil.isBlank(ownSecret)) {
                log.error("[平台注册拒绝] 下级平台 {} 未设置独立口令。平台不允许回落租户共享口令，"
                                + "请在下级平台管理里为该编号设置认证口令后再注册。",
                        device.getDeviceIdentification());
                throw BizException.wrap("下级平台未设置独立认证口令，拒绝注册");
            }
            return ownSecret;
        }
        return StrUtil.isNotBlank(ownSecret) ? ownSecret : tenantConfig.getPassword();
    }

    private void verifyDevicePassword(SIPRequest request, Response response, VideoDeviceResultVO deviceResultVO) throws NoSuchAlgorithmException, ParseException, SipException {
        AuthorizationHeader authHead = (AuthorizationHeader) request.getHeader(AuthorizationHeader.NAME);
        TenantSipConfig tenantConfig = TenantSipConfigHolder.get();
        String password = resolveRegisterPassword(deviceResultVO, tenantConfig);
        if (authHead == null && StrUtil.isNotBlank(password)) {
            // 回复401
            response = getMessageFactory().createResponse(Response.UNAUTHORIZED, request);
            new DigestServerAuthenticationHelper().generateChallenge(getHeaderFactory(), response, tenantConfig.getDomain());
            sipSender.transmitRequest(request.getLocalAddress().getHostAddress(), response);
            throw BizException.wrap("Invalid password, 401 unauthorized");
        }

        // 校验密码是否正确
        boolean passwordCorrect = new DigestServerAuthenticationHelper().doAuthenticatePlainTextPassword(request, password);
        if (!passwordCorrect) {
            // 回复403
            response = getMessageFactory().createResponse(Response.FORBIDDEN, request);
            response.setReasonPhrase("wrong password");
            sipSender.transmitRequest(request.getLocalAddress().getHostAddress(), response);
            throw BizException.wrap("Wrong password,密码/SIP服务器ID错误, 回复403");
        }
    }

    /**
     * 补齐设备的运行参数默认值，返回是否真的补了。
     *
     * <p>只填空缺，绝不覆盖用户在页面上配置过的值——这些字段一旦有值就是用户的意图。
     */
    private boolean applyRuntimeDefaults(VideoDeviceResultVO device) {
        boolean filled = false;
        if (device.getKeepaliveInterval() == null) {
            device.setKeepaliveInterval(VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS);
            filled = true;
        }
        if (device.getKeepaliveTimeoutCount() == null) {
            device.setKeepaliveTimeoutCount(VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT);
            filled = true;
        }
        if (StrUtil.isBlank(device.getStreamMode())) {
            device.setStreamMode(VideoDeviceDefaults.STREAM_MODE);
            filled = true;
        }
        // 建档时还没有默认节点、后来才配上的设备，这里补绑一次；已经绑到具体节点的不动。
        if (VideoDeviceDefaults.isAutoMediaIdentification(device.getMediaIdentification())) {
            String bound = videoMediaServerService.resolveBindingMediaIdentification();
            if (!VideoDeviceDefaults.isAutoMediaIdentification(bound)) {
                device.setMediaIdentification(bound);
                filled = true;
            }
        }
        return filled;
    }

    /**
     * 本次 REGISTER 报文的联系方式是否与库里记录的不一致。
     *
     * <p>只比对平台下发命令真正依赖的三项：地址、端口、传输协议。
     */
    private boolean contactChanged(VideoDeviceResultVO device, SIPRequest request,
                                   RemoteAddressInfo addressInfo) {
        return !Objects.equals(device.getHost(), addressInfo.getHost())
                || !Objects.equals(device.getPort(), addressInfo.getPort())
                || !Objects.equals(device.getTransport(), extractTransportProtocol(request).getValue());
    }

    /**
     * 补充更新设备信息
     */
    private void fullUpdateDeviceInfo(VideoDeviceResultVO device, SIPRequest request,
                                      RemoteAddressInfo addressInfo) {

        device.setExpires(request.getExpires().getExpires())
                .setHost(addressInfo.getHost())
                .setPort(addressInfo.getPort())
                .setAccessEndpoint(addressInfo.getHost() + StrPool.COLON + addressInfo.getPort())
                .setLocalHost(request.getLocalAddress().getHostAddress())
                .setTransport(extractTransportProtocol(request).getValue())
                .setRegisterTime(DateUtil.now());
    }


    /**
     * 提取传输协议
     */
    private TransportProtocolEnum extractTransportProtocol(SIPRequest request) {
        return Optional.ofNullable((ViaHeader) request.getHeader(ViaHeader.NAME))
                .map(ViaHeader::getTransport)
                .flatMap(TransportProtocolEnum::fromValue)
                .orElse(TransportProtocolEnum.UDP);
    }

    /**
     * 构建注册成功的响应
     *
     * @param request 请求
     * @return {@link Response} 响应
     */
    private Response buildSuccessResponse(Request request) throws ParseException {
        // 携带授权头并且密码正确
        Response response = getMessageFactory().createResponse(Response.OK, request);
        // 添加date头
        SIPDateHeader dateHeader = new SIPDateHeader();
        // 使用自己修改的
        GbSipDate gbSipDate = new GbSipDate(Calendar.getInstance(Locale.ENGLISH).getTimeInMillis());
        dateHeader.setDate(gbSipDate);
        response.addHeader(dateHeader);

        // 添加Contact头
        response.addHeader(request.getHeader(ContactHeader.NAME));
        // 添加Expires头
        response.addHeader(request.getExpires());

        return response;
    }

}
