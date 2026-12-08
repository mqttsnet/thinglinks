package com.mqttsnet.thinglinks.video.gb28181.platform;

import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 测试专用的「owner + runtime 合并视图」。
 *
 * <p>生产代码里注册状态分成 {@code PlatformRegisterOwnerCache}（归属与期望状态，永久）
 * 与 {@code PlatformRegisterRuntimeCache}（REGISTER 运行态，带 TTL）两份。本类只是让
 * 用例能用一个对象描述一次注册的完整状态，再由 {@code toOwner} / {@code toRuntime}
 * 拆进两个 store——纯内存夹具，不序列化、不进 Redis。</p>
 *
 * <p>它取代了已删除的旧 {@code PlatformRegisterCache}：那个类是把归属、运行态和
 * <b>明文凭据</b>混在一把带 TTL 的全局 Hash 里的旧缓存格式，随一次性迁移机制一并移除。
 * 本夹具刻意不保留 username / password 两个字段。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
class CombinedRegisterFixture {

    private Long platformId;
    private Long tenantId;
    private String serverGbId;
    private String serverGbDomain;
    private String serverIp;
    private Integer serverPort;
    private String deviceGbId;
    private String transport;
    private String sipIp;
    private Integer sipPort;
    private Integer expires;
    private Integer registerExpires;

    private String callId;
    private String fromTag;
    private Long cseq;
    private boolean authorizationRetried;
    private PlatformRegisterRuntimeCache.RegistrationState state;
    private Long nextRetryAt;
    private Long registeredAt;
    private Long expiresAt;
    private Integer effectiveExpires;
    private String remoteIp;
    private Integer remotePort;
}
