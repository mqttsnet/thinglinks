package com.mqttsnet.thinglinks.tds.support;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 子表寻址：把「子表名」解析成引擎能定位的 {@link TableRef}。子表名是
 * {@code 超表名 + "_" + 设备标识} 的拼接，设备标识可能含下划线，<b>反向拆分不可靠</b>。
 *
 * <p>三级：L1 进程缓存 → L2 引擎侧索引（写入路径登记）→ L3 元数据最长前缀匹配兜底。
 * <b>缓存 key 必须带库名</b>，否则串租户且不报错。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class SubTableResolver {

    /**
     * L1 容量上限。超过即整体清空重建——设备量级下命中率本就高，
     * 这里要的是「不会无界增长」而不是精确的 LRU，换用带淘汰策略的缓存需引入额外依赖。
     */
    private static final int MAX_CACHE_SIZE = 100_000;

    /**
     * key 形如 {@code 库名 + '\0' + 子表名}，天然按租户分片。
     */
    private final Map<String, TableRef> cache = new ConcurrentHashMap<>();

    /**
     * 解析子表名。
     *
     * <p>物理子表引擎（TDengine）直接返回子表名本身，不查缓存也不查索引。
     */
    public TableRef resolve(TdsEngineManager manager, String db, String subTableName) {
        if (manager.physicalSubTable()) {
            return TableRef.ofPhysical(subTableName);
        }
        String key = cacheKey(db, subTableName);
        TableRef cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        TableRef resolved = manager.lookupSubTable(db, subTableName)
            .orElseGet(() -> resolveByPrefix(manager, db, subTableName));
        if (resolved == null) {
            // 解析不出归属时退化成「按子表名当宽表名查」：让引擎去报「表不存在」，
            // 比在这里抛一个上层看不懂的寻址异常更有指向性
            log.warn("sub table not resolvable, fallback to raw name. db={} subTable={}", db, subTableName);
            return TableRef.ofPhysical(subTableName);
        }
        put(key, resolved);
        return resolved;
    }

    /**
     * 登记一次子表归属（写入路径调用）。已在缓存里则跳过引擎侧写入，热路径稳态零额外往返。
     */
    public void register(TdsEngineManager manager, String db, String subTableName,
                         String superTableName, String deviceIdentification) {
        if (manager.physicalSubTable()
            || StrUtil.hasBlank(db, subTableName, superTableName, deviceIdentification)) {
            return;
        }
        String key = cacheKey(db, subTableName);
        if (cache.containsKey(key)) {
            return;
        }
        TableRef ref = TableRef.ofLogical(subTableName, superTableName, deviceIdentification);
        manager.registerSubTable(db, ref);
        put(key, ref);
    }

    /**
     * 丢弃某个库的全部缓存（删超表时调用，避免指向已删除的宽表）。
     */
    public void evictDatabase(String db) {
        String prefix = db + '\0';
        cache.keySet().removeIf(key -> key.startsWith(prefix));
    }

    /**
     * L3：列出该库全部超表，取最长前缀匹配。
     *
     * <p>歧义只在「超表 A 与超表 A_x 同时存在」时才可能出现，取最长匹配即选中 A_x。
     * 由于 L2 由写入路径填充且三元组权威，L3 只在索引丢失时生效，实际风险可忽略。
     */
    private TableRef resolveByPrefix(TdsEngineManager manager, String db, String subTableName) {
        List<String> stables = manager.listSuperTables(db);
        if (stables == null || stables.isEmpty()) {
            return null;
        }
        String matched = null;
        for (String stable : stables) {
            if (StrUtil.isBlank(stable) || !subTableName.startsWith(stable + "_")) {
                continue;
            }
            if (matched == null || stable.length() > matched.length()) {
                matched = stable;
            }
        }
        if (matched == null) {
            return null;
        }
        String device = subTableName.substring(matched.length() + 1);
        TableRef ref = TableRef.ofLogical(subTableName, matched, device);
        manager.registerSubTable(db, ref);
        return ref;
    }

    private void put(String key, TableRef ref) {
        if (cache.size() >= MAX_CACHE_SIZE) {
            log.info("sub table cache reached {} entries, clearing", MAX_CACHE_SIZE);
            cache.clear();
        }
        cache.put(key, ref);
    }

    private static String cacheKey(String db, String subTableName) {
        return db + '\0' + subTableName;
    }

    /**
     * 仅供测试观察缓存规模。
     */
    Optional<Integer> cacheSize() {
        return Optional.of(cache.size());
    }
}
