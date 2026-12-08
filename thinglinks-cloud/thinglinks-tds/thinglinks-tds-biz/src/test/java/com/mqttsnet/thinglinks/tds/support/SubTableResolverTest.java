package com.mqttsnet.thinglinks.tds.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 子表寻址。逻辑子表引擎（ClickHouse / IoTDB）拿到的只有子表名，
 * 必须解析出「宽表 + 设备标识」才能查，解析错了就是查错设备的数据。
 *
 * @author mqttsnet
 */
@DisplayName("子表寻址")
class SubTableResolverTest {

    @Test
    @DisplayName("物理子表引擎直通，不查索引也不查元数据")
    void physicalEngineShortCircuits() {
        TdsEngineManager engine = mock(TdsEngineManager.class);
        when(engine.physicalSubTable()).thenReturn(true);

        TableRef ref = new SubTableResolver().resolve(engine, "tenant_db", "svc_device1");

        assertThat(ref.targetTable()).isEqualTo("svc_device1");
        assertThat(ref.requiresDeviceFilter()).isFalse();
        verify(engine, never()).lookupSubTable(anyString(), anyString());
        verify(engine, never()).listSuperTables(anyString());
    }

    /**
     * 子表名是「超表名 + '_' + 设备标识」的拼接，而设备标识本身可能含下划线，
     * 直接按最后一个下划线拆会拆错。最长前缀匹配才拆得对。
     */
    @Test
    @DisplayName("按最长前缀匹配拆出超表与设备标识")
    void resolvesByLongestPrefix() {
        TdsEngineManager engine = mock(TdsEngineManager.class);
        when(engine.physicalSubTable()).thenReturn(false);
        when(engine.lookupSubTable(anyString(), anyString())).thenReturn(Optional.empty());
        when(engine.listSuperTables("tenant_db"))
            .thenReturn(List.of("common_p1_v1_temp", "common_p1_v1_temp_high"));

        TableRef ref = new SubTableResolver()
            .resolve(engine, "tenant_db", "common_p1_v1_temp_high_dev_01");

        assertThat(ref.superTableName()).isEqualTo("common_p1_v1_temp_high");
        assertThat(ref.deviceIdentification()).isEqualTo("dev_01");
        assertThat(ref.subTableName()).isEqualTo("common_p1_v1_temp_high_dev_01");
        // 兜底解析出来的结果要回写引擎索引，下次不用再扫元数据
        verify(engine).registerSubTable(anyString(), any());
    }

    /**
     * 同名超表在每个租户库里都存在。缓存 key 不带库名的话，A 租户的映射会被 B 租户读到 ——
     * 这类串租户的错值不会报错，只会悄悄查错库的数据。
     */
    @Test
    @DisplayName("缓存按租户库名分片，不串租户")
    void cacheIsScopedPerTenantDatabase() {
        TdsEngineManager engine = mock(TdsEngineManager.class);
        when(engine.physicalSubTable()).thenReturn(false);
        when(engine.lookupSubTable(anyString(), anyString())).thenReturn(Optional.empty());
        when(engine.listSuperTables("tenant_a")).thenReturn(List.of("svc"));
        when(engine.listSuperTables("tenant_b")).thenReturn(List.of("svc"));

        SubTableResolver resolver = new SubTableResolver();
        resolver.resolve(engine, "tenant_a", "svc_device1");
        resolver.resolve(engine, "tenant_b", "svc_device1");

        // 两个租户各自解析，谁也不能命中对方的缓存
        verify(engine).listSuperTables("tenant_a");
        verify(engine).listSuperTables("tenant_b");
    }

    @Test
    @DisplayName("命中引擎索引时不再扫元数据")
    void indexHitSkipsMetadataScan() {
        TdsEngineManager engine = mock(TdsEngineManager.class);
        when(engine.physicalSubTable()).thenReturn(false);
        when(engine.lookupSubTable("tenant_db", "svc_device1"))
            .thenReturn(Optional.of(TableRef.ofLogical("svc_device1", "svc", "device1")));

        TableRef ref = new SubTableResolver().resolve(engine, "tenant_db", "svc_device1");

        assertThat(ref.superTableName()).isEqualTo("svc");
        assertThat(ref.deviceIdentification()).isEqualTo("device1");
        verify(engine, never()).listSuperTables(anyString());
    }

    /**
     * 解析不出来时退化成「按原名当表查」，让引擎去报「表不存在」——
     * 比在寻址层抛一个上层看不懂的异常更有指向性。
     */
    @Test
    @DisplayName("解析不出归属时退化为原名，不抛寻址异常")
    void fallsBackToRawNameWhenUnresolvable() {
        TdsEngineManager engine = mock(TdsEngineManager.class);
        when(engine.physicalSubTable()).thenReturn(false);
        when(engine.lookupSubTable(anyString(), anyString())).thenReturn(Optional.empty());
        when(engine.listSuperTables(anyString())).thenReturn(List.of("other_stable"));

        TableRef ref = new SubTableResolver().resolve(engine, "tenant_db", "svc_device1");

        assertThat(ref.targetTable()).isEqualTo("svc_device1");
        assertThat(ref.requiresDeviceFilter()).isFalse();
    }
}
