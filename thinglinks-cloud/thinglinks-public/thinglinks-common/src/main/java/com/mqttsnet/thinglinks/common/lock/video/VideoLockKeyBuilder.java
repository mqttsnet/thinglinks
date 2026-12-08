package com.mqttsnet.thinglinks.common.lock.video;

import java.time.Duration;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.lock.LockKeyTable;

/**
 * Video 模块分布式锁 Key 构建器
 * <p>
 * 参照 {@link com.mqttsnet.thinglinks.common.lock.link.LinkLockKeyBuilder} 实现。
 * 使用 {@code DistributedLock.tryLockAndRun()} 进行分布式锁操作。
 * 每个 {@code forXxx} 工厂都必须用 {@link LockScope} 声明三种语义之一：
 * 显式租户锁、业务上有意全局的锁，或依靠雪花 ID / {@code mediaIdentification}
 * 等系统级身份保证唯一的锁。新增工厂不得省略该声明。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-05
 */
public class VideoLockKeyBuilder implements CacheKeyBuilder {

    /** Machine-checkable declaration required on every public video lock factory. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    public @interface LockScope {
        Scope value();
    }

    public enum Scope {
        TENANT_EXPLICIT,
        INTENTIONALLY_GLOBAL,
        GLOBAL_BY_IDENTITY
    }

    private static final Duration OUTBOUND_RESOURCE_LOCK_EXPIRE = Duration.ofSeconds(240);

    private String table;
    private String field = "id";
    private Duration expire = Duration.ofSeconds(30);

    private VideoLockKeyBuilder(String table) {
        this.table = table;
    }

    // ==================== 静态工厂方法 ====================

    /**
     * 录像计划执行锁
     * <p>防止同一计划被多个实例/线程同时执行</p>
     * <p><b>Global by identity:</b> planId 是系统级雪花 ID，不依赖租户段去重。</p>
     *
     * @param planId 计划ID
     * @return CacheKey
     */
    @LockScope(Scope.GLOBAL_BY_IDENTITY)
    public static CacheKey forRecordPlanExecute(Long planId) {
        return new VideoLockKeyBuilder("recordPlan")
                .field("execute")
                .expire(Duration.ofSeconds(60))
                .key(String.valueOf(planId));
    }

    /**
     * 录像文件保存去重锁（租户级）。
     * <p>防止同一录像文件被重复保存（on_record_mp4 回调重试场景）</p>
     * <p>必须带租户维度：文件名由设备编号与时间拼出，两个租户完全可能产生同名文件。
     * 不带租户时其中一条会被当成重复处理直接跳过，既不上传 OSS 也不落库。
     * 文件名不是受控输入，用 {@code component} 编码长度前缀避免分隔符歧义。</p>
     *
     * @param tenantId 租户ID
     * @param fileName 文件名
     * @return CacheKey
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forRecordFileSave(long tenantId, String fileName) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("recordFile")
                .field("save")
                .expire(Duration.ofSeconds(30))
                .key(tenantId + ":" + component(requireText(fileName, "fileName")));
    }

    /**
     * SSRC 池孤儿对账锁
     * <p>防止集群多节点同时执行对账导致重复释放</p>
     * <p><b>Global by identity:</b> mediaIdentification 是持久化的
     * {@code node@tenantId} 系统级复合身份。</p>
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return CacheKey
     */
    @LockScope(Scope.GLOBAL_BY_IDENTITY)
    public static CacheKey forSsrcReconcile(String mediaIdentification) {
        return new VideoLockKeyBuilder("ssrcPool")
                .field("reconcile")
                .expire(Duration.ofSeconds(90))
                .key(mediaIdentification);
    }

    /**
     * SSRC 池管理接口锁
     * <p>防止 reset / reconcile 管理操作与定时任务并发冲突</p>
     * <p><b>Global by identity:</b> mediaIdentification 是持久化的
     * {@code node@tenantId} 系统级复合身份。</p>
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return CacheKey
     */
    @LockScope(Scope.GLOBAL_BY_IDENTITY)
    public static CacheKey forSsrcAdmin(String mediaIdentification) {
        return new VideoLockKeyBuilder("ssrcPool")
                .field("admin")
                .expire(Duration.ofSeconds(30))
                .key(mediaIdentification);
    }

    /**
     * 通道级播放互斥锁。
     * <p>防止同一 (设备, 通道) 上同时跑多个 play 流程：用户主动 Play 与
     * {@code StreamAutoRecoveryListener} 自动重试若并行进入 PlayService.play，
     * 第二个会重新分配 SSRC/streamId，撞上 ZLM "stream already exists"，
     * 失败回滚时还会把第一个已开的 RTP 接收服务器一并关掉，把用户的画面也一起干掉。
     * <p>持锁期间第二个 play 入口排队，进来后能命中第一个刚建好的 SsrcTransaction 直接复用。
     * 过期 25s = INVITE 等待 10s + 资源分配 + ZLM Hook，留足缓冲。
     *
     * <p>锁维度必须包含租户：国标编号只在租户内唯一，不带租户时两个租户用相同
     * 设备加通道编号会互相阻塞点播。</p>
     *
     * @param tenantId              租户ID；国标编号只在租户内唯一
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forChannelPlay(long tenantId,
                                          String deviceIdentification,
                                          String channelIdentification) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("playChannel")
                .field("invite")
                .expire(Duration.ofSeconds(25))
                .key(tenantId + ":"
                        + component(requireText(deviceIdentification, "deviceIdentification"))
                        + component(requireText(channelIdentification, "channelIdentification")));
    }

    /**
     * 设备 {@code protocol_config} 写互斥锁。
     * <p>REGISTER/DeviceInfo patch、UI 更新和 Catalog 全量收尾都必须使用同一把锁，
     * 用于削减并发竞争；提交期正确性由事务内的设备行锁保证。120 秒租期高于普通
     * 30 秒锁，是因为 Catalog 收尾可能在一个事务内逐行更新大量通道后再写设备同步标记。</p>
     *
     * @param tenantId             租户ID；国标编号只在租户内唯一
     * @param deviceIdentification 设备国标编号
     * @return 所有设备配置写入口共享的原始锁 key
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forDeviceConfigWrite(long tenantId, String deviceIdentification) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("deviceConfig")
                .field("write")
                .expire(Duration.ofSeconds(120))
                .key(tenantId + ":" + deviceIdentification);
    }

    /**
     * 设备 SIP SUBSCRIBE 生命周期互斥锁。
     *
     * <p>锁维度显式包含租户、设备和逻辑事件，避免不同租户的相同国标编号互相阻塞；
     * 60 秒租期覆盖生命周期层 6 秒 SIP 应答等待以及缓存读写。</p>
     *
     * @param tenantId             租户ID
     * @param deviceIdentification 设备国标编号
     * @param eventType            订阅逻辑事件值，例如 Catalog
     * @return 订阅生命周期锁 key
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forDeviceSubscription(long tenantId,
                                                 String deviceIdentification,
                                                 String eventType) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("deviceSubscribe")
                .field("lifecycle")
                .expire(Duration.ofSeconds(60))
                .key(tenantId + ":" + deviceIdentification + ":" + eventType);
    }

    /**
     * 上联平台注册状态迁移锁。
     * <p>全局注册 Hash 不按租户分区，因此锁直接以全局唯一 platformId 隔离；
     * start/stop、响应回调与多实例 scheduler 必须共用此锁。</p>
     */
    @LockScope(Scope.GLOBAL_BY_IDENTITY)
    public static CacheKey forPlatformRegister(long platformId) {
        if (platformId <= 0) {
            throw new IllegalArgumentException("platformId must be positive");
        }
        return new VideoLockKeyBuilder("platformRegister")
                .field("lifecycle")
                .expire(Duration.ofSeconds(30))
                .key(String.valueOf(platformId));
    }



    /**
     * SIP 服务器编号占用锁。**有意全局，不带租户段。**
     *
     * <p>sipId 要求跨租户唯一，而 {@code DATASOURCE_COLUMN} 下每个租户一个库，
     * 单库的 UNIQUE 约束跨不了租户，唯一性只能由这把锁加全局 Hash 判重共同保证。
     * 因此锁维度取 sipId 本身，不能带租户——带了就退化成"每个租户各锁各的"，
     * 两个租户仍可并发写入相同 sipId。</p>
     *
     * <p>粒度取单个 sipId 而不是一把全局大锁，不同编号的申请之间不互相排队。</p>
     *
     * <p>租期 150 秒：持锁期间要走完"判重、写租户库、刷新全局 Hash"三步，
     * 其中第三步会去抢 {@link #forSipTenantConfigCacheRefresh()}（120 秒租期），
     * 所以本锁必须比它长。两把锁的获取顺序恒为"先本锁、后刷新锁"，无反向路径，
     * 不会死锁。</p>
     *
     * @param sipId SIP 服务器编号（20 位数字）
     * @return 跨租户共用的 sipId 占用锁 key
     */
    @LockScope(Scope.INTENTIONALLY_GLOBAL)
    public static CacheKey forSipIdRegistration(String sipId) {
        return new VideoLockKeyBuilder("sipIdRegistration")
                .field("occupy")
                .expire(Duration.ofSeconds(150))
                .key(component(requireText(sipId, "sipId")));
    }

    /**
     * RecordInfo 持久恢复对账锁。**有意全局，不带租户段。**
     *
     * <p>一轮对账扫的是全租户注册表，语义上就是"整轮"，按租户分锁会让这个语义消失。
     * 多个副本同时扫同一份注册表会对同一批 delivery 重复 dispatch，所以必须单点执行。</p>
     *
     * <p>类内的 {@code AtomicBoolean} 只防同一个 JVM 内的重入，跨副本无效——
     * 这把锁补的正是那一层。</p>
     *
     * <p>租期 60 秒，远长于 5 秒的调度间隔：拿不到锁的副本直接跳过本轮，
     * 不重试也不阻塞，下一轮自然会再来。</p>
     */
    @LockScope(Scope.INTENTIONALLY_GLOBAL)
    public static CacheKey forCascadeRecordReconcile() {
        return new VideoLockKeyBuilder("cascadeRecordReconcile")
                .field("round")
                .expire(Duration.ofSeconds(60))
                .key("global");
    }

    /**
     * 语音对讲恢复对账锁。**有意全局，不带租户段。**
     *
     * <p>与 {@link #forCascadeRecordReconcile()} 同理：整轮扫全租户，多副本并发会
     * 对同一批待恢复会话重复执行恢复动作。</p>
     */
    @LockScope(Scope.INTENTIONALLY_GLOBAL)
    public static CacheKey forAudioBroadcastReconcile() {
        return new VideoLockKeyBuilder("audioBroadcastReconcile")
                .field("round")
                .expire(Duration.ofSeconds(60))
                .key("global");
    }

    /**
     * 全局 SIP 租户配置 Hash 刷新锁。
     * <p>刷新会扫描全局 Hash、删除当前租户的失效 field 并批量写回 enabled rows，
     * 所有租户和服务实例必须共用这一把锁。</p>
     */
    @LockScope(Scope.INTENTIONALLY_GLOBAL)
    public static CacheKey forSipTenantConfigCacheRefresh() {
        return new VideoLockKeyBuilder("sipTenantConfig")
                .field("refresh")
                .expire(Duration.ofSeconds(120))
                .key("global");
    }

    /**
     * ZLM Hook 凭据写锁，精确到流媒体节点。
     * <p><b>Global by identity:</b> mediaIdentification 是已校验的
     * {@code node@tenantId} 系统级复合身份。</p>
     * <p>凭据的创建、轮换、启用、吊销都是"读回当前值、比对归属、再写回"三步，
     * 中间不能被另一个实例插入。原实现用 Redis 侧 CAS 保证，改用本锁把这三步串起来，
     * 语义相同且不依赖 CAS 原语。</p>
     * <p>凭据轮换是低频运维操作，不在 Hook 回调热路径上，串行化的代价可以忽略。
     * Hook 校验只读不写，不走这把锁。</p>
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return CacheKey
     */
    @LockScope(Scope.GLOBAL_BY_IDENTITY)
    public static CacheKey forHookCredential(String mediaIdentification) {
        return new VideoLockKeyBuilder("mediaHookCredential")
                .field("write")
                .expire(Duration.ofSeconds(30))
                .key(mediaIdentification);
    }

    /**
     * 出站 RTP 会话注册表写锁。
     * <p>创建会话时需在当前租户单 Hash 内检查 Call-ID 唯一性。</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forSendRtpRegistry(long tenantId) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("sendRtpSession")
                .field("registry")
                .expire(Duration.ofSeconds(30))
                .key(String.valueOf(tenantId));
    }

    /**
     * 出站 RTP 会话状态迁移锁，精确到租户、媒体节点与 SSRC。
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forSendRtpSession(long tenantId,
                                             String mediaIdentification,
                                             String ssrc) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("sendRtpSession")
                .field("state")
                .expire(Duration.ofSeconds(30))
                .key(tenantId + ":" + SendRtpInfoCacheKeyBuilder.tupleField(mediaIdentification, ssrc));
    }

    /**
     * Serializes the external stop and the multi-step owner lease cleanup across service instances.
     * Kept distinct from the short state-transition lock because cleanup performs a media-node call.
     * <p><b>Tenant explicit:</b> tenantId is physically encoded before media/SSRC identity.</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forSendRtpCleanup(long tenantId,
                                             String mediaIdentification,
                                             String ssrc) {
        requirePositiveTenant(tenantId);
        return new VideoLockKeyBuilder("sendRtpSession")
                .field("cleanup")
                // Worst cleanup path serializes inspect -> stop -> inspect. With default media
                // REST retry settings this is ~201s; keep a static floor above it. The caller
                // raises the lease further for larger runtime media-rest configurations.
                .expire(Duration.ofSeconds(240))
                .key(tenantId + ":" + SendRtpInfoCacheKeyBuilder.tupleField(mediaIdentification, ssrc));
    }

    /**
     * Serializes resource allocation for retransmitted/concurrent superior INVITEs sharing Call-ID.
     * <p><b>Tenant explicit:</b> Call-ID is not assumed globally unique.</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forSuperiorInvite(long tenantId, String callId) {
        requirePositiveTenant(tenantId);
        if (callId == null || callId.isBlank()) {
            throw new IllegalArgumentException("callId must not be blank");
        }
        return new VideoLockKeyBuilder("sendRtpSession")
                .field("invite")
                // Covers SSRC/port claim plus the bounded final persistence fence.
                // Durability still comes from resourceLeaseId and exact pool-owner checks.
                .expire(Duration.ofSeconds(240))
                .key(tenantId + ":" + callId.length() + ":" + callId);
    }

    /**
     * 出站 RTP 发送端口池锁，按租户与媒体节点隔离。
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forSendRtpPortPool(long tenantId, String mediaIdentification) {
        requirePositiveTenant(tenantId);
        String media = requireText(mediaIdentification, "mediaIdentification");
        return new VideoLockKeyBuilder("sendRtpPortPool")
                .field("maintenance")
                .expire(OUTBOUND_RESOURCE_LOCK_EXPIRE)
                .key(tenantId + ":" + component(media));
    }

    /**
     * Serializes rare outbound SSRC pool maintenance without serializing normal claims.
     * <p><b>Tenant explicit:</b> tenantId is physically encoded before the media identity.</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forOutboundSsrcPoolMaintenance(long tenantId,
                                                          String mediaIdentification) {
        requirePositiveTenant(tenantId);
        String media = requireText(mediaIdentification, "mediaIdentification");
        return new VideoLockKeyBuilder("outboundSsrcPool")
                .field("maintenance")
                .expire(OUTBOUND_RESOURCE_LOCK_EXPIRE)
                .key(tenantId + ":" + component(media));
    }

    /**
     * Exact outbound SSRC lease lock used by claim, cleanup, persist fencing and reconcile.
     * <p><b>Tenant explicit:</b> SSRC and media identity are unique only inside the tenant scope.</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forOutboundSsrcLease(long tenantId,
                                                String mediaIdentification,
                                                String ssrc) {
        requirePositiveTenant(tenantId);
        String media = requireText(mediaIdentification, "mediaIdentification");
        String expectedSsrc = requireGbSsrc(ssrc);
        return new VideoLockKeyBuilder("outboundSsrcPool")
                .field("lease")
                .expire(OUTBOUND_RESOURCE_LOCK_EXPIRE)
                .key(tenantId + ":" + component(media) + component(expectedSsrc));
    }

    /**
     * Exact outbound RTP source-port lease lock.
     * <p><b>Tenant explicit:</b> the same media/port tuple may exist in another tenant.</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forSendRtpPortLease(long tenantId,
                                               String mediaIdentification,
                                               int port) {
        requirePositiveTenant(tenantId);
        String media = requireText(mediaIdentification, "mediaIdentification");
        if (port <= 0 || port > 65535 || (port & 1) != 0) {
            throw new IllegalArgumentException("port must be an even value in 1..65535");
        }
        return new VideoLockKeyBuilder("sendRtpPortPool")
                .field("lease")
                .expire(OUTBOUND_RESOURCE_LOCK_EXPIRE)
                .key(tenantId + ":" + component(media) + component(String.valueOf(port)));
    }

    /**
     * Serializes Hook credential rotation, ZLM configuration, and media-node DB lifecycle.
     * <p><b>Tenant explicit:</b> tenantId is physically encoded before mediaIdentification.</p>
     * The 120-second CacheKey expiry is fallback metadata; the HMAC lifecycle service passes a
     * stricter runtime lease derived from the configured REST retry budget.
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forZlmHookCredentialLifecycle(long tenantId, String mediaIdentification) {
        requirePositiveTenant(tenantId);
        if (mediaIdentification == null || mediaIdentification.isBlank()) {
            throw new IllegalArgumentException("mediaIdentification must not be blank");
        }
        return new VideoLockKeyBuilder("zlmHookCredential")
                .field("lifecycle")
                .expire(Duration.ofSeconds(120))
                .key(tenantId + ":" + mediaIdentification.length() + ":" + mediaIdentification);
    }

    /**
     * 语音对讲会话屏障状态迁移锁。
     * <p><b>Tenant explicit:</b> sessionId is scoped to its tenant.</p>
     * <p>publishReady/deviceReady 来自不同协议入口，必须跨实例串行合并同一会话快照，
     * 并由锁内的 rtpStarted fencing 只产生一个启动资格。</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forAudioBroadcastSession(long tenantId, String sessionId) {
        requirePositiveTenant(tenantId);
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        return new VideoLockKeyBuilder("audioBroadcast")
                .field("barrier")
                .expire(Duration.ofSeconds(15))
                .key(tenantId + ":" + sessionId.length() + ":" + sessionId);
    }

    /**
     * Long-running audio cleanup lock, intentionally distinct from the 15-second barrier lock.
     * <p><b>Tenant explicit:</b> sessionId is scoped to its tenant.</p>
     */
    @LockScope(Scope.TENANT_EXPLICIT)
    public static CacheKey forAudioBroadcastCleanup(long tenantId, String sessionId) {
        requirePositiveTenant(tenantId);
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        return new VideoLockKeyBuilder("audioBroadcast")
                .field("cleanup")
                .expire(Duration.ofSeconds(120))
                .key(tenantId + ":" + sessionId.length() + ":" + sessionId);
    }

    private static void requirePositiveTenant(long tenantId) {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireGbSsrc(String ssrc) {
        if (ssrc == null || ssrc.length() != 10
                || (ssrc.charAt(0) != '0' && ssrc.charAt(0) != '1')) {
            throw new IllegalArgumentException("ssrc must be a ten-digit GB28181 value");
        }
        for (int index = 0; index < ssrc.length(); index++) {
            char character = ssrc.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException("ssrc must contain ASCII digits only");
            }
        }
        return ssrc;
    }

    private static String component(String value) {
        return value.length() + ":" + value;
    }

    // ==================== 链式方法 ====================

    public VideoLockKeyBuilder field(String field) {
        this.field = field;
        return this;
    }

    public VideoLockKeyBuilder expire(Duration expire) {
        this.expire = expire;
        return this;
    }

    // ==================== CacheKeyBuilder 接口实现 ====================

    @Override
    public VideoLockKeyBuilder setTenantId(Long tenantId) {
        // 设备配置锁等需要租户隔离的工厂方法已把 tenantId 显式编码进 value，忽略 ambient setter。
        return this;
    }

    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getTable() {
        return LockKeyTable.LOCK_PREFIX + ":" + table;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.VIDEO;
    }

    @Override
    public String getField() {
        return field;
    }

    @Override
    public ValueType getValueType() {
        return null;
    }

    @Override
    public Duration getExpire() {
        return expire;
    }
}
