package com.mqttsnet.thinglinks.system.service.tenant;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.session.SaTerminalInfo;
import com.mqttsnet.basic.exception.BizException;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.listener.SaTokenListenerForSimple;
import cn.hutool.crypto.digest.DigestUtil;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CacheOps;
import com.mqttsnet.basic.exception.UnauthorizedException;
import com.mqttsnet.basic.exception.code.ExceptionCode;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

/** 单设备共用一个撤销标识，每次刷新或切换企业均轮换一次性凭证。 */
@Service
@RequiredArgsConstructor
public class UserSessionService extends SaTokenListenerForSimple {
    private static final String PREFIX = "thinglinks:auth:v2:";
    private final CacheOps cacheOps;

    public String accountVersion(Long userId) {
        return UserSessionVersion.current(userId);
    }

    public boolean isCurrent(Long userId, String version, String family) {
        return accountVersion(userId).equals(version)
                && SaManager.getSaTokenDao().get(PREFIX + "revoked:" + family) == null;
    }

    public String saveGrant(String payload, String access, String family, long timeout) {
        String refresh = UUID.randomUUID().toString();
        long ttl = timeout < 0 ? -1 : Math.multiplyExact(timeout, 2);
        Duration duration = ttl < 0 ? null : Duration.ofSeconds(ttl);
        cacheOps.set(new CacheKey(grantKey(refresh), duration), payload);
        SaManager.getSaTokenDao().set(familyKey(access), family, ttl);
        SaManager.getSaTokenDao().set(rotationKey(access), grantKey(refresh), ttl);
        SaManager.getSaTokenDao().set(PREFIX + "access:" + family, access, ttl);
        return refresh;
    }

    // Redis DEL 的返回值决定跨节点的唯一成功者。本地缓存只返回请求的键数，需同步读取和删除。
    private final Object[] consumeLocks = java.util.stream.IntStream.range(0, 64)
            .mapToObj(index -> new Object()).toArray();

    public String inspect(String refresh) {
        return readGrant(requireGrantKey(refresh));
    }

    public void consume(String refresh) {
        consumeKey(requireGrantKey(refresh));
    }

    /** 切换企业和刷新竞争同一个一次性凭证。 */
    public String rotateForSwitch(String access) {
        String key = SaManager.getSaTokenDao().get(rotationKey(access));
        if (key == null) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }
        return consumeKey(key);
    }

    private String requireGrantKey(String refresh) {
        if (refresh == null || refresh.length() != 36) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }
        return grantKey(refresh);
    }

    private String readGrant(String key) {
        CacheResult<String> cached = cacheOps.get(key);
        if (cached == null || cached.getValue() == null) {
            throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
        }
        return cached.getValue();
    }

    private String consumeKey(String key) {
        synchronized (grantLock(key)) {
            String payload = readGrant(key);
            if (!Long.valueOf(1).equals(cacheOps.del(key))) {
                throw UnauthorizedException.wrap(ExceptionCode.JWT_TOKEN_EXPIRED);
            }
            return payload;
        }
    }

    private Object grantLock(String key) {
        return consumeLocks[Math.floorMod(key.hashCode(), consumeLocks.length)];
    }

    // Sa-Token 也会在设备数达到上限或禁止并发登录时主动淘汰会话。
    @Override
    public void doLogout(String loginType, Object loginId, String tokenValue) {
        discardGrant(loginType, tokenValue);
    }

    @Override
    public void doKickout(String loginType, Object loginId, String tokenValue) {
        discardGrant(loginType, tokenValue);
    }

    @Override
    public void doReplaced(String loginType, Object loginId, String tokenValue) {
        discardGrant(loginType, tokenValue);
    }

    private void discardGrant(String loginType, String access) {
        if (!StpUtil.TYPE.equals(loginType)) {
            return;
        }
        String key = SaManager.getSaTokenDao().get(rotationKey(access));
        if (key != null) {
            synchronized (grantLock(key)) {
                cacheOps.del(key);
            }
        }
    }

    public void revokeUser(Long userId, boolean kickout) {
        UserSessionVersion.invalidate(userId);
        if (kickout) {
            StpUtil.kickout(userId);
        } else {
            StpUtil.logout(userId);
        }
    }

    public static String accountHandle(long userId) {
        return "account." + userId;
    }

    public SaSession findOnlineAccount(String reference) {
        if (reference == null) {
            return null;
        }
        String prefix = reference.startsWith("account.") ? "account." : StpUtil.getStpLogic().splicingKeySession("");
        if (!reference.startsWith(prefix)) {
            return null;
        }
        Long userId = positiveId(reference.substring(prefix.length()));
        return userId == null ? null : StpUtil.getSessionByLoginId(userId, false);
    }

    public static String deviceHandle(long userId, String access) {
        return "device." + userId + "." + DigestUtil.sha256Hex(access);
    }

    public void revokeDevice(String reference, boolean kickout) {
        if (!reference.startsWith("device.")) {
            // 已打开的旧版管理页面可能仍回传旧的 token 参数。
            revokeToken(reference, kickout);
            return;
        }
        String[] parts = reference.split("\\.", -1);
        Long userId = parts.length == 3 ? positiveId(parts[1]) : null;
        if (userId == null || !parts[2].matches("[0-9a-f]{64}")) {
            throw BizException.wrap("设备标识无效，请刷新列表");
        }

        // 原 access 即使已经轮换或过期，已有索引也能定位到同一设备的最新会话。
        String family = SaManager.getSaTokenDao().get(PREFIX + "family:" + parts[2]);
        if (family != null) {
            String current = SaManager.getSaTokenDao().get(PREFIX + "access:" + family);
            if (current != null) {
                Object owner = StpUtil.getLoginIdByToken(current);
                if (owner == null || userId.toString().equals(owner.toString())) {
                    revokeToken(current, kickout);
                    return;
                }
            }
        }
        // 滚动升级中，为旧会话仅扫描指定账号的终端。
        SaSession account = StpUtil.getSessionByLoginId(userId, false);
        if (account != null) {
            for (SaTerminalInfo terminal : account.terminalListCopy()) {
                if (reference.equals(deviceHandle(userId, terminal.getTokenValue()))) {
                    revokeToken(terminal.getTokenValue(), kickout);
                    return;
                }
            }
        }
        throw BizException.wrap("设备已下线，请刷新列表");
    }

    private Long positiveId(String value) {
        try {
            long id = Long.parseLong(value);
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public void revokeToken(String access, boolean kickout) {
        String family = SaManager.getSaTokenDao().get(familyKey(access));
        try {
            if (family != null) {
                long remaining = SaManager.getSaTokenDao().getTimeout(PREFIX + "access:" + family);
                long configured = StpUtil.getStpLogic().getConfigOrGlobal().getTimeout();
                long ttl = configured < 0 || remaining == -1 ? -1 : Math.max(2 * configured, remaining);
                SaManager.getSaTokenDao().set(PREFIX + "revoked:" + family, "1", ttl);
                String newest = SaManager.getSaTokenDao().get(PREFIX + "access:" + family);
                if (newest != null && !newest.equals(access)) {
                    endAccess(newest, kickout);
                }
            }
        } finally {
            endAccess(access, kickout);
        }
    }

    private void endAccess(String access, boolean kickout) {
        if (kickout) {
            StpUtil.kickoutByTokenValue(access);
        } else {
            StpUtil.logoutByTokenValue(access);
        }
    }

    private String grantKey(String refresh) {
        return PREFIX + "refresh:" + DigestUtil.sha256Hex(refresh);
    }

    private String rotationKey(String access) {
        return PREFIX + "rotation:" + DigestUtil.sha256Hex(access);
    }

    private String familyKey(String access) {
        return PREFIX + "family:" + DigestUtil.sha256Hex(access);
    }
}
