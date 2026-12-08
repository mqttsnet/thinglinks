package com.mqttsnet.thinglinks.video.manager.platform;

import com.mqttsnet.basic.base.manager.SuperManager;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterOwnerCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;

import java.util.List;
import java.util.Optional;

/**
 * 级联平台 Manager 接口（biz 数据持久化层 — DB + 注册缓存原始操作）。
 * <p>同时承担：
 * <ul>
 *   <li>DB CRUD（{@link SuperManager}）</li>
 *   <li>级联注册全局 Hash 缓存（注册状态 / Keepalive 续期定时任务遍历用）</li>
 * </ul>
 *
 * @author mqttsnet
 */
public interface VideoPlatformManager extends SuperManager<VideoPlatform> {

    int LEGACY_REGISTER_MIGRATION_MAX_FIELDS = 1_000;

    VideoPlatform getByServerGbId(String serverGbId);


    void putRegisterOwnerCache(Long platformId, PlatformRegisterOwnerCache cache);

    Optional<PlatformRegisterOwnerCache> getRegisterOwnerCache(Long platformId);

    void removeRegisterOwnerCache(Long platformId);

    List<PlatformRegisterOwnerCache> listAllRegisterOwners();

    void putRegisterRuntimeCache(Long platformId, PlatformRegisterRuntimeCache cache);

    Optional<PlatformRegisterRuntimeCache> getRegisterRuntimeCache(Long platformId);

    void removeRegisterRuntimeCache(Long platformId);

    List<PlatformRegisterRuntimeCache> listAllRegisterRuntimes();

    void touchRegisterRuntimeTtl();
}
