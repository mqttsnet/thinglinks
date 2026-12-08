package com.mqttsnet.thinglinks.video.gb28181.platform;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.context.VideoTenantOrganizationScope;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterOwnerCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.platform.VideoPlatformManager;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import gov.nist.javax.sip.message.SIPResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.sip.ResponseEvent;
import javax.sip.SipFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContactHeader;
import javax.sip.header.ExpiresHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.WWWAuthenticateHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Maintains the upstream-platform REGISTER lifecycle.
 *
 * <p>The persistent owner cache is the desired-state decision. The short-lived runtime cache only
 * contains the current SIP transaction and registration outcome. Database credentials are loaded
 * through the tenant-aware service immediately before a network operation and are never copied to
 * either cache.</p>
 */
@Slf4j
@Service
public class PlatformRegisterService {

    private static final long INITIAL_CSEQ = 1L;
    private static final long RENEW_BEFORE_MILLIS = 30_000L;
    private static final long RETRY_DELAY_MILLIS = 30_000L;
    private static final int LOCK_RETRY_TIMES = 60;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 50L;

    private final PlatformCascadeCommander cascadeCommander;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final VideoPlatformManager videoPlatformManager;
    private final VideoPlatformService videoPlatformService;
    private final DistributedLock distributedLock;

    @Autowired
    public PlatformRegisterService(PlatformCascadeCommander cascadeCommander,
                                   SIPSender sipSender,
                                   TenantSipConfigProvider tenantSipConfigProvider,
                                   VideoPlatformManager videoPlatformManager,
                                   VideoPlatformService videoPlatformService,
                                   DistributedLock distributedLock) {
        this.cascadeCommander = cascadeCommander;
        this.sipSender = sipSender;
        this.tenantSipConfigProvider = tenantSipConfigProvider;
        this.videoPlatformManager = videoPlatformManager;
        this.videoPlatformService = videoPlatformService;
        this.distributedLock = distributedLock;
    }

    /** Starts or replaces a desired registration under the caller's tenant organization. */
    public void startCascade(VideoPlatform platform) {
        doRegister(platform);
        log.info("[平台注册] 手动启动: platformId={}", platform == null ? null : platform.getId());
    }

    /**
     * Starts a new transaction. This method remains public for compatibility with the previous
     * service API, but enforces the same owner identity contract as {@link #startCascade}.
     */
    public void doRegister(VideoPlatform platform) {
        OwnerIdentity identity = requireStartIdentity(platform);
        RegistrationDispatch dispatch;
        try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                identity.tenantId(), identity.organizationId(), null)) {
            dispatch = withPlatformLock(identity.platformId(), () -> {
                VideoPlatform current = loadValidPlatform(identity);
                if (current == null) {
                    throw new IllegalStateException("platform is not enabled for the current organization");
                }
                PlatformRegisterOwnerCache owner = ownerSnapshot(current, identity);
                videoPlatformManager.putRegisterOwnerCache(identity.platformId(), owner);
                return prepareRegisterLocked(owner, current);
            });
        }
        observeDispatch(dispatch);
    }

    /**
     * Removes the owner first. Runtime cleanup and the best-effort UNREGISTER happen only after the
     * desired-state decision has succeeded.
     */
    public void stopCascade(Long platformId) {
        OwnerIdentity callerIdentity = requireCallerIdentity(platformId);
        try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                callerIdentity.tenantId(), callerIdentity.organizationId(), null)) {
            withPlatformLock(platformId, () -> {
                PlatformRegisterOwnerCache owner = getOwner(platformId);
                if (owner == null) {
                    throw new IllegalStateException("register owner is absent");
                }
                requireSameIdentity(callerIdentity, owner);
                VideoPlatform platform = loadOwnedPlatform(callerIdentity);
                if (platform == null) {
                    throw new IllegalStateException("platform is not owned by the current organization");
                }

                videoPlatformManager.removeRegisterOwnerCache(platformId);
                RuntimeException runtimeDeleteFailure = null;
                try {
                    videoPlatformManager.removeRegisterRuntimeCache(platformId);
                } catch (RuntimeException failure) {
                    runtimeDeleteFailure = failure;
                }

                bestEffortUnregister(platform);
                if (runtimeDeleteFailure != null) {
                    throw runtimeDeleteFailure;
                }
                return null;
            });
        }
    }

    /** Rebuilds missing runtime state and renews due registrations from persistent owners. */
    @Scheduled(fixedRate = 30000, initialDelay = 60000)
    public void refreshRegistrations() {
        runIsolated(true, () -> {
            List<PlatformRegisterOwnerCache> owners;
            try {
                owners = copyOwners(videoPlatformManager.listAllRegisterOwners());
            } catch (RuntimeException traversalFailure) {
                throw aggregateFailure("refresh", 0, 1);
            }
            int failures = 0;
            int attempted = 0;
            for (PlatformRegisterOwnerCache traversalOwner : owners) {
                attempted++;
                try {
                    refreshOwner(traversalOwner);
                } catch (RuntimeException ownerFailure) {
                    failures++;
                    log.warn("[平台注册] 续期失败: platformId={}, errorType={}",
                            traversalOwner == null ? null : traversalOwner.getPlatformId(),
                            ownerFailure.getClass().getSimpleName());
                }
            }
            if (failures > 0) {
                throw aggregateFailure("refresh", attempted, failures);
            }
            return null;
        });
    }

    private void refreshOwner(PlatformRegisterOwnerCache traversalOwner) {
        OwnerIdentity traversalIdentity = requireOwnerIdentity(traversalOwner);
        RegistrationDispatch dispatch;
        try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                traversalIdentity.tenantId(), traversalIdentity.organizationId(), null)) {
            dispatch = withPlatformLock(traversalIdentity.platformId(), () -> {
                PlatformRegisterOwnerCache currentOwner = getOwner(traversalIdentity.platformId());
                if (currentOwner == null) {
                    return null;
                }
                requireSameIdentity(traversalIdentity, currentOwner);
                VideoPlatform platform = loadValidPlatform(traversalIdentity);
                if (platform == null) {
                    removeDesiredStateLocked(traversalIdentity.platformId());
                    return null;
                }

                PlatformRegisterOwnerCache refreshedOwner = ownerSnapshot(platform, traversalIdentity);
                videoPlatformManager.putRegisterOwnerCache(traversalIdentity.platformId(), refreshedOwner);
                PlatformRegisterRuntimeCache runtime = getRuntime(traversalIdentity.platformId());
                return needsRegistration(runtime, System.currentTimeMillis())
                        ? prepareRegisterLocked(refreshedOwner, platform) : null;
            });
        }
        observeDispatch(dispatch);
    }

    /** Sends Keepalive only while both a valid owner and an unexpired runtime exist. */
    @Scheduled(fixedRate = 60000, initialDelay = 120000)
    public void sendKeepalives() {
        runIsolated(true, () -> {
            List<PlatformRegisterOwnerCache> owners;
            try {
                owners = copyOwners(videoPlatformManager.listAllRegisterOwners());
            } catch (RuntimeException traversalFailure) {
                throw aggregateFailure("keepalive", 0, 1);
            }
            int failures = 0;
            int attempted = 0;
            for (PlatformRegisterOwnerCache traversalOwner : owners) {
                attempted++;
                try {
                    keepaliveOwner(traversalOwner);
                } catch (RuntimeException ownerFailure) {
                    failures++;
                    log.warn("[平台注册] Keepalive 失败: platformId={}, errorType={}",
                            traversalOwner == null ? null : traversalOwner.getPlatformId(),
                            ownerFailure.getClass().getSimpleName());
                }
            }
            if (failures > 0) {
                throw aggregateFailure("keepalive", attempted, failures);
            }
            return null;
        });
    }

    private void keepaliveOwner(PlatformRegisterOwnerCache traversalOwner) {
        OwnerIdentity traversalIdentity = requireOwnerIdentity(traversalOwner);
        try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                traversalIdentity.tenantId(), traversalIdentity.organizationId(), null)) {
            withPlatformLock(traversalIdentity.platformId(), () -> {
                PlatformRegisterOwnerCache currentOwner = getOwner(traversalIdentity.platformId());
                if (currentOwner == null) {
                    return null;
                }
                requireSameIdentity(traversalIdentity, currentOwner);
                PlatformRegisterRuntimeCache currentRuntime = getRuntime(traversalIdentity.platformId());
                VideoPlatform platform = loadValidPlatform(traversalIdentity);
                if (platform == null) {
                    removeDesiredStateLocked(traversalIdentity.platformId());
                    return null;
                }
                if (isRegistered(currentRuntime, System.currentTimeMillis())) {
                    if (!cascadeCommander.keepalive(platform)) {
                        throw new IllegalStateException("platform keepalive send failed");
                    }
                    videoPlatformManager.touchRegisterRuntimeTtl();
                }
                return null;
            });
        }
    }

    /** Entry point shared by the transaction future and RegisterResponseProcessor. */
    public void handleRegisterResponse(ResponseEvent event) {
        runIsolated(false, () -> {
            handleRegisterResponseIsolated(event);
            return null;
        });
    }

    private void handleRegisterResponseIsolated(ResponseEvent event) {
        if (event == null || !(event.getResponse() instanceof SIPResponse response)) {
            return;
        }
        CSeqHeader cseqHeader = response.getCSeqHeader();
        CallIdHeader callIdHeader = response.getCallIdHeader();
        if (cseqHeader == null || callIdHeader == null
                || !Request.REGISTER.equalsIgnoreCase(cseqHeader.getMethod())) {
            return;
        }

        PlatformRegisterRuntimeCache located = findRuntimeByCallId(callIdHeader.getCallId());
        if (located == null) {
            return;
        }
        PlatformRegisterOwnerCache owner = getOwner(located.getPlatformId());
        OwnerIdentity identity = ownerIdentity(owner);
        if (identity == null) {
            return;
        }

        RegistrationDispatch dispatch;
        try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                identity.tenantId(), identity.organizationId(), null)) {
            dispatch = withPlatformLock(identity.platformId(), () ->
                    handleMatchedResponseLocked(identity, response));
        }
        observeDispatch(dispatch);
    }

    private RegistrationDispatch handleMatchedResponseLocked(OwnerIdentity expectedIdentity,
                                                               SIPResponse response) {
        PlatformRegisterOwnerCache currentOwner = getOwner(expectedIdentity.platformId());
        if (currentOwner == null) {
            return null;
        }
        requireSameIdentity(expectedIdentity, currentOwner);
        PlatformRegisterRuntimeCache currentRuntime = getRuntime(expectedIdentity.platformId());
        VideoPlatform platform = loadValidPlatform(expectedIdentity);
        if (platform == null) {
            removeDesiredStateLocked(expectedIdentity.platformId());
            return null;
        }
        if (!matches(currentRuntime, response)) {
            return null;
        }

        int status = response.getStatusCode();
        if (status == Response.UNAUTHORIZED) {
            return retryWithAuthorizationLocked(currentOwner, currentRuntime, platform, response);
        }
        if (status == Response.OK) {
            markRegisteredLocked(currentRuntime, response);
            return null;
        }
        if (status >= Response.OK) {
            scheduleRetryIfMatchesLocked(expectedIdentity, currentRuntime.getCallId(),
                    currentRuntime.getCseq(), currentRuntime.getFromTag());
            log.warn("[平台注册] REGISTER 失败: platformId={}, status={}",
                    expectedIdentity.platformId(), status);
        }
        return null;
    }

    private RegistrationDispatch retryWithAuthorizationLocked(PlatformRegisterOwnerCache owner,
                                                               PlatformRegisterRuntimeCache runtime,
                                                               VideoPlatform platform,
                                                               SIPResponse response) {
        if (runtime.getState() != PlatformRegisterRuntimeCache.RegistrationState.PENDING
                || runtime.isAuthorizationRetried()) {
            scheduleRetryIfMatchesLocked(requireOwnerIdentity(owner), runtime.getCallId(),
                    runtime.getCseq(), runtime.getFromTag());
            return null;
        }
        WWWAuthenticateHeader challenge =
                (WWWAuthenticateHeader) response.getHeader(WWWAuthenticateHeader.NAME);
        if (challenge == null) {
            scheduleRetryIfMatchesLocked(requireOwnerIdentity(owner), runtime.getCallId(),
                    runtime.getCseq(), runtime.getFromTag());
            log.warn("[平台注册] 401 缺少认证挑战: platformId={}", runtime.getPlatformId());
            return null;
        }
        Integer requestedExpires = runtime.getRequestedExpires();
        if (requestedExpires == null || requestedExpires <= 0) {
            transitionToRetryWaitLocked(runtime);
            log.warn("[平台注册] 401 缺少有效的原请求周期: platformId={}", runtime.getPlatformId());
            return null;
        }

        long nextCseq = runtime.getCseq() + 1L;
        runtime.setAuthorizationRetried(true);
        runtime.setCseq(nextCseq);
        runtime.setNextRetryAt(System.currentTimeMillis() + RETRY_DELAY_MILLIS);
        videoPlatformManager.putRegisterRuntimeCache(runtime.getPlatformId(), runtime);

        try {
            CallIdHeader callId = SipFactory.getInstance().createHeaderFactory()
                    .createCallIdHeader(runtime.getCallId());
            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    cascadeCommander.registerWithAuthAsync(platform, callId, runtime.getFromTag(),
                            nextCseq, challenge, requestedExpires);
            return new RegistrationDispatch(requireOwnerIdentity(owner), runtime, future);
        } catch (Exception constructionFailure) {
            scheduleRetryIfMatchesLocked(requireOwnerIdentity(owner), runtime.getCallId(),
                    nextCseq, runtime.getFromTag());
            log.warn("[平台注册] 构造认证 REGISTER 失败: platformId={}, errorType={}",
                    runtime.getPlatformId(), constructionFailure.getClass().getSimpleName());
            return null;
        }
    }

    private void markRegisteredLocked(PlatformRegisterRuntimeCache runtime, SIPResponse response) {
        if (runtime.getState() == PlatformRegisterRuntimeCache.RegistrationState.REGISTERED) {
            return;
        }
        InetAddress remoteAddress = response.getRemoteAddress();
        if (remoteAddress == null) {
            transitionToRetryWaitLocked(runtime);
            log.warn("[平台注册] REGISTER 200 缺少网络对端: platformId={}", runtime.getPlatformId());
            return;
        }
        int effectiveExpires = resolveEffectiveExpires(response, runtime.getRequestedExpires());
        if (effectiveExpires <= 0) {
            transitionToRetryWaitLocked(runtime);
            log.warn("[平台注册] REGISTER 200 有效期非法: platformId={}, expires={}",
                    runtime.getPlatformId(), effectiveExpires);
            return;
        }

        long now = System.currentTimeMillis();
        runtime.setState(PlatformRegisterRuntimeCache.RegistrationState.REGISTERED);
        runtime.setRegisteredAt(now);
        runtime.setEffectiveExpires(effectiveExpires);
        runtime.setExpiresAt(now + effectiveExpires * 1000L);
        runtime.setRemoteIp(remoteAddress.getHostAddress());
        runtime.setRemotePort(response.getRemotePort());
        runtime.setNextRetryAt(null);
        videoPlatformManager.putRegisterRuntimeCache(runtime.getPlatformId(), runtime);
        log.info("[平台注册] REGISTER 成功: platformId={}, expires={}",
                runtime.getPlatformId(), effectiveExpires);
    }

    public String getCallId(Long platformId) {
        PlatformRegisterRuntimeCache runtime = getRuntime(platformId);
        return runtime == null ? null : runtime.getCallId();
    }

    public void removeCallId(Long platformId) {
        if (platformId == null || platformId <= 0L) {
            return;
        }
        withPlatformLock(platformId, () -> {
            PlatformRegisterRuntimeCache runtime = getRuntime(platformId);
            if (runtime != null) {
                runtime.setCallId(null);
                runtime.setFromTag(null);
                runtime.setCseq(null);
                videoPlatformManager.putRegisterRuntimeCache(platformId, runtime);
            }
            return null;
        });
    }

    public boolean isRegistered(Long platformId) {
        if (platformId == null || platformId <= 0L) {
            return false;
        }
        try {
            Boolean registered = withPlatformLock(platformId, () ->
                    ownerIdentity(getOwner(platformId)) != null
                            && isRegistered(getRuntime(platformId), System.currentTimeMillis()));
            return Boolean.TRUE.equals(registered);
        } catch (RuntimeException cacheFailure) {
            log.warn("[平台注册] 状态读取失败并拒绝: platformId={}, errorType={}",
                    platformId, cacheFailure.getClass().getSimpleName());
            return false;
        }
    }

    /** Fail-closed authorization against the exact address of a valid REGISTER response. */
    public boolean isRegisteredPeer(Long platformId, String peerIp) {
        byte[] peerAddress = normalizePeerAddress(peerIp);
        if (platformId == null || platformId <= 0L || peerAddress == null) {
            return false;
        }
        try {
            Boolean matched = withPlatformLock(platformId, () -> {
                if (ownerIdentity(getOwner(platformId)) == null) {
                    return false;
                }
                PlatformRegisterRuntimeCache runtime = getRuntime(platformId);
                if (!isRegistered(runtime, System.currentTimeMillis())) {
                    return false;
                }
                byte[] registeredAddress = normalizePeerAddress(runtime.getRemoteIp());
                return registeredAddress != null && Arrays.equals(registeredAddress, peerAddress);
            });
            return Boolean.TRUE.equals(matched);
        } catch (RuntimeException cacheFailure) {
            log.warn("[平台注册] 注册对端校验失败并拒绝: platformId={}, errorType={}",
                    platformId, cacheFailure.getClass().getSimpleName());
            return false;
        }
    }

    private RegistrationDispatch prepareRegisterLocked(PlatformRegisterOwnerCache owner,
                                                       VideoPlatform platform) {
        int requestedExpires = cascadeCommander.resolveRegisterExpires(platform);
        String localIp = resolveLocalIp(platform);
        String transport = StrUtil.blankToDefault(platform.getTransport(), "UDP");
        CallIdHeader callId = sipSender.getNewCallIdHeader(localIp, transport);
        if (callId == null) {
            PlatformRegisterRuntimeCache retry = emptyRuntime(platform.getId(), requestedExpires);
            transitionToRetryWaitLocked(retry);
            log.warn("[平台注册] 获取 CallId 失败: platformId={}", platform.getId());
            return null;
        }

        String fromTag = SipUtils.getNewFromTag();
        PlatformRegisterRuntimeCache pending = PlatformRegisterRuntimeCache.builder()
                .platformId(platform.getId())
                .callId(callId.getCallId())
                .fromTag(fromTag)
                .cseq(INITIAL_CSEQ)
                .authorizationRetried(false)
                .state(PlatformRegisterRuntimeCache.RegistrationState.PENDING)
                .nextRetryAt(System.currentTimeMillis() + RETRY_DELAY_MILLIS)
                .requestedExpires(requestedExpires)
                .build();
        videoPlatformManager.putRegisterRuntimeCache(platform.getId(), pending);
        CompletableFuture<SipSubscribe.EventResult<?>> future =
                cascadeCommander.registerAsync(platform, callId, fromTag, INITIAL_CSEQ);
        return new RegistrationDispatch(requireOwnerIdentity(owner), pending, future);
    }

    private void observeDispatch(RegistrationDispatch dispatch) {
        if (dispatch == null) {
            return;
        }
        PlatformRegisterRuntimeCache transaction = dispatch.transaction();
        CompletableFuture<SipSubscribe.EventResult<?>> future = dispatch.future();
        if (future == null) {
            scheduleRetryFromCapturedOwner(dispatch.identity(), transaction);
            return;
        }
        future.whenComplete((result, failure) -> runIsolated(false, () -> {
            if (failure != null) {
                scheduleRetryFromCapturedOwner(dispatch.identity(), transaction);
                log.warn("[平台注册] REGISTER 事务未完成: platformId={}, cseq={}, errorType={}",
                        transaction.getPlatformId(), transaction.getCseq(),
                        failure.getClass().getSimpleName());
                return null;
            }
            if (result != null && result.event instanceof ResponseEvent responseEvent) {
                handleRegisterResponseIsolated(responseEvent);
            } else {
                scheduleRetryFromCapturedOwner(dispatch.identity(), transaction);
            }
            return null;
        }));
    }

    private void scheduleRetryFromCapturedOwner(OwnerIdentity capturedIdentity,
                                                PlatformRegisterRuntimeCache transaction) {
        try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                capturedIdentity.tenantId(), capturedIdentity.organizationId(), null)) {
            withPlatformLock(capturedIdentity.platformId(), () -> {
                scheduleRetryIfMatchesLocked(capturedIdentity, transaction.getCallId(),
                        transaction.getCseq(), transaction.getFromTag());
                return null;
            });
        } catch (RuntimeException callbackFailure) {
            log.warn("[平台注册] REGISTER 失败回调处理失败: platformId={}, errorType={}",
                    capturedIdentity.platformId(), callbackFailure.getClass().getSimpleName());
        }
    }

    private void scheduleRetryIfMatchesLocked(OwnerIdentity expectedIdentity, String callId,
                                              Long cseq, String fromTag) {
        PlatformRegisterOwnerCache currentOwner = getOwner(expectedIdentity.platformId());
        if (currentOwner == null || !sameIdentity(expectedIdentity, currentOwner)) {
            return;
        }
        PlatformRegisterRuntimeCache runtime = getRuntime(expectedIdentity.platformId());
        if (runtime != null && callId != null && callId.equals(runtime.getCallId())
                && cseq != null && cseq.equals(runtime.getCseq())
                && fromTag != null && fromTag.equals(runtime.getFromTag())) {
            transitionToRetryWaitLocked(runtime);
        }
    }

    private void transitionToRetryWaitLocked(PlatformRegisterRuntimeCache runtime) {
        runtime.setCallId(null);
        runtime.setFromTag(null);
        runtime.setCseq(null);
        runtime.setAuthorizationRetried(false);
        runtime.setState(PlatformRegisterRuntimeCache.RegistrationState.RETRY_WAIT);
        runtime.setRegisteredAt(null);
        runtime.setExpiresAt(null);
        runtime.setEffectiveExpires(null);
        runtime.setRemoteIp(null);
        runtime.setRemotePort(null);
        runtime.setNextRetryAt(System.currentTimeMillis() + RETRY_DELAY_MILLIS);
        videoPlatformManager.putRegisterRuntimeCache(runtime.getPlatformId(), runtime);
    }

    private PlatformRegisterRuntimeCache emptyRuntime(Long platformId, int requestedExpires) {
        return PlatformRegisterRuntimeCache.builder()
                .platformId(platformId)
                .requestedExpires(requestedExpires)
                .build();
    }

    private boolean matches(PlatformRegisterRuntimeCache runtime, SIPResponse response) {
        if (runtime == null || runtime.getCallId() == null || runtime.getCseq() == null
                || runtime.getState() == null) {
            return false;
        }
        CallIdHeader callId = response.getCallIdHeader();
        CSeqHeader cseq = response.getCSeqHeader();
        FromHeader from = response.getFromHeader();
        return callId != null && runtime.getCallId().equals(callId.getCallId())
                && cseq != null && runtime.getCseq().equals(cseq.getSeqNumber())
                && from != null && runtime.getFromTag() != null
                && runtime.getFromTag().equals(from.getTag());
    }

    private int resolveEffectiveExpires(SIPResponse response, Integer requestedExpires) {
        ExpiresHeader expires = (ExpiresHeader) response.getHeader(ExpiresHeader.NAME);
        if (expires != null && expires.getExpires() >= 0) {
            return expires.getExpires();
        }
        ContactHeader contact = (ContactHeader) response.getHeader(ContactHeader.NAME);
        if (contact != null && contact.getExpires() >= 0) {
            return contact.getExpires();
        }
        return requestedExpires == null ? 0 : requestedExpires;
    }

    private PlatformRegisterRuntimeCache findRuntimeByCallId(String callId) {
        if (StrUtil.isBlank(callId)) {
            return null;
        }
        List<PlatformRegisterRuntimeCache> runtimes = videoPlatformManager.listAllRegisterRuntimes();
        if (runtimes == null) {
            return null;
        }
        for (PlatformRegisterRuntimeCache runtime : runtimes) {
            if (runtime != null && callId.equals(runtime.getCallId())) {
                return runtime;
            }
        }
        return null;
    }

    private boolean needsRegistration(PlatformRegisterRuntimeCache runtime, long now) {
        if (runtime == null || runtime.getState() == null) {
            return true;
        }
        if (runtime.getState() == PlatformRegisterRuntimeCache.RegistrationState.RETRY_WAIT
                || runtime.getState() == PlatformRegisterRuntimeCache.RegistrationState.PENDING) {
            return runtime.getNextRetryAt() == null || runtime.getNextRetryAt() <= now;
        }
        return runtime.getState() != PlatformRegisterRuntimeCache.RegistrationState.REGISTERED
                || runtime.getExpiresAt() == null
                || runtime.getExpiresAt() - now <= RENEW_BEFORE_MILLIS;
    }

    private boolean isRegistered(PlatformRegisterRuntimeCache runtime, long now) {
        return runtime != null
                && runtime.getState() == PlatformRegisterRuntimeCache.RegistrationState.REGISTERED
                && runtime.getExpiresAt() != null
                && runtime.getExpiresAt() > now
                && StrUtil.isNotBlank(runtime.getRemoteIp());
    }

    private PlatformRegisterOwnerCache ownerSnapshot(VideoPlatform platform, OwnerIdentity identity) {
        return PlatformRegisterOwnerCache.builder()
                .platformId(identity.platformId())
                .tenantId(identity.tenantId())
                .createdOrgId(identity.organizationId())
                .serverGbId(platform.getServerGbId())
                .serverGbDomain(platform.getServerGbDomain())
                .serverIp(platform.getServerIp())
                .serverPort(platform.getServerPort())
                .deviceGbId(platform.getDeviceGbId())
                .transport(platform.getTransport())
                .sipIp(platform.getSipIp())
                .sipPort(platform.getSipPort())
                .expires(platform.getExpires())
                .registerExpires(platform.getRegisterExpires())
                .build();
    }

    private OwnerIdentity requireStartIdentity(VideoPlatform platform) {
        if (platform == null || platform.getId() == null || platform.getId() <= 0L) {
            throw new IllegalStateException("platformId must be positive");
        }
        Long tenantId = ContextUtil.getTenantId();
        Long organizationId = ContextUtil.getCurrentCompanyId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("tenantId must be positive");
        }
        return new OwnerIdentity(platform.getId(), tenantId, organizationId);
    }

    private OwnerIdentity requireCallerIdentity(Long platformId) {
        if (platformId == null || platformId <= 0L) {
            throw new IllegalStateException("platformId must be positive");
        }
        Long tenantId = ContextUtil.getTenantId();
        Long organizationId = ContextUtil.getCurrentCompanyId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("tenantId must be positive");
        }
        return new OwnerIdentity(platformId, tenantId, organizationId);
    }

    private OwnerIdentity requireOwnerIdentity(PlatformRegisterOwnerCache owner) {
        OwnerIdentity identity = ownerIdentity(owner);
        if (identity == null) {
            throw new IllegalStateException("register owner identity is invalid");
        }
        return identity;
    }

    private OwnerIdentity ownerIdentity(PlatformRegisterOwnerCache owner) {
        if (owner == null || owner.getPlatformId() == null || owner.getPlatformId() <= 0L
                || owner.getTenantId() == null || owner.getTenantId() <= 0L) {
            return null;
        }
        return new OwnerIdentity(owner.getPlatformId(), owner.getTenantId(), owner.getCreatedOrgId());
    }

    private void requireSameIdentity(OwnerIdentity expected, PlatformRegisterOwnerCache actual) {
        if (!sameIdentity(expected, actual)) {
            throw new IllegalStateException("register owner identity changed during operation");
        }
    }

    private boolean sameIdentity(OwnerIdentity expected, PlatformRegisterOwnerCache actual) {
        return actual != null
                && Objects.equals(expected.platformId(), actual.getPlatformId())
                && Objects.equals(expected.tenantId(), actual.getTenantId());
    }

    private VideoPlatform loadValidPlatform(OwnerIdentity identity) {
        VideoPlatform platform = loadOwnedPlatform(identity);
        return platform != null && Boolean.TRUE.equals(platform.getEnable()) ? platform : null;
    }

    private VideoPlatform loadOwnedPlatform(OwnerIdentity identity) {
        VideoPlatform platform = videoPlatformService.getById(identity.platformId());
        return platform != null
                && Objects.equals(identity.platformId(), platform.getId())
                ? platform : null;
    }

    private void removeDesiredStateLocked(Long platformId) {
        videoPlatformManager.removeRegisterOwnerCache(platformId);
        videoPlatformManager.removeRegisterRuntimeCache(platformId);
    }

    private void bestEffortUnregister(VideoPlatform platform) {
        try {
            String localIp = resolveLocalIp(platform);
            String transport = StrUtil.blankToDefault(platform.getTransport(), "UDP");
            CallIdHeader callId = sipSender.getNewCallIdHeader(localIp, transport);
            if (callId != null) {
                cascadeCommander.unregister(platform, callId);
            }
        } catch (RuntimeException unregisterFailure) {
            log.warn("[平台注册] 注销失败: platformId={}, errorType={}",
                    platform.getId(), unregisterFailure.getClass().getSimpleName());
        }
    }

    private String resolveLocalIp(VideoPlatform platform) {
        return StrUtil.isNotBlank(platform.getSipIp()) ? platform.getSipIp()
                : tenantSipConfigProvider.resolve().getEffectiveHost();
    }

    private PlatformRegisterOwnerCache getOwner(Long platformId) {
        if (platformId == null || platformId <= 0L) {
            return null;
        }
        return videoPlatformManager.getRegisterOwnerCache(platformId).orElse(null);
    }

    private PlatformRegisterRuntimeCache getRuntime(Long platformId) {
        if (platformId == null || platformId <= 0L) {
            return null;
        }
        return videoPlatformManager.getRegisterRuntimeCache(platformId).orElse(null);
    }

    private List<PlatformRegisterOwnerCache> copyOwners(List<PlatformRegisterOwnerCache> owners) {
        return owners == null ? List.of() : new ArrayList<>(owners);
    }

    private byte[] normalizePeerAddress(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        String candidate = value.trim();
        if (candidate.startsWith("[") && candidate.endsWith("]")) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        int zoneIndex = candidate.indexOf('%');
        if (zoneIndex >= 0) {
            candidate = candidate.substring(0, zoneIndex);
        }
        if (!InetAddresses.isInetAddress(candidate)) {
            return null;
        }
        byte[] address = InetAddresses.forString(candidate).getAddress();
        if (address.length == 16 && isIpv4Mapped(address)) {
            address = Arrays.copyOfRange(address, 12, 16);
        }
        boolean unspecified = true;
        for (byte octet : address) {
            if (octet != 0) {
                unspecified = false;
                break;
            }
        }
        return unspecified ? null : address;
    }

    private boolean isIpv4Mapped(byte[] address) {
        if (address.length != 16 || address[10] != (byte) 0xff || address[11] != (byte) 0xff) {
            return false;
        }
        for (int index = 0; index < 10; index++) {
            if (address[index] != 0) {
                return false;
            }
        }
        return true;
    }

    private RuntimeException aggregateFailure(String operation, int attempted, int failures) {
        return new IllegalStateException("platform registration " + operation
                + " failed: attempted=" + attempted + ", failed=" + failures);
    }

    private <T> T withPlatformLock(Long platformId, Supplier<T> action) {
        if (platformId == null || platformId <= 0L) {
            return null;
        }
        CacheKey lockKey = VideoLockKeyBuilder.forPlatformRegister(platformId);
        boolean locked;
        try {
            locked = distributedLock.lock(lockKey.getKey(), lockKey.getExpire().toMillis(),
                    LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
        } catch (Exception lockFailure) {
            log.warn("[平台注册] 获取锁失败: platformId={}, errorType={}",
                    platformId, lockFailure.getClass().getSimpleName());
            throw new IllegalStateException("platform registration lock is unavailable");
        }
        if (!locked) {
            log.warn("[平台注册] 获取锁超时: platformId={}", platformId);
            throw new IllegalStateException("platform registration lock is unavailable");
        }
        try {
            return action.get();
        } finally {
            try {
                distributedLock.releaseLock(lockKey.getKey());
            } catch (Exception unlockFailure) {
                log.warn("[平台注册] 释放锁失败: platformId={}, errorType={}",
                        platformId, unlockFailure.getClass().getSimpleName());
            }
        }
    }

    private <T> T runIsolated(boolean createTrace, Supplier<T> action) {
        ContextSnapshot snapshot = captureContext();
        try {
            ContextUtil.remove();
            MDC.clear();
            if (createTrace) {
                ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
            }
            return action.get();
        } finally {
            restoreContext(snapshot);
        }
    }

    private ContextSnapshot captureContext() {
        Map<String, String> context = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        return new ContextSnapshot(context, mdc == null ? null : new HashMap<>(mdc));
    }

    private void restoreContext(ContextSnapshot snapshot) {
        ContextUtil.remove();
        if (!snapshot.context().isEmpty()) {
            ContextUtil.setLocalMap(new HashMap<>(snapshot.context()));
        }
        if (snapshot.mdc() == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(new HashMap<>(snapshot.mdc()));
        }
    }

    private record OwnerIdentity(Long platformId, Long tenantId, Long organizationId) {
    }

    private record RegistrationDispatch(OwnerIdentity identity,
                                        PlatformRegisterRuntimeCache transaction,
                                        CompletableFuture<SipSubscribe.EventResult<?>> future) {
    }

    private record ContextSnapshot(Map<String, String> context, Map<String, String> mdc) {
    }
}
