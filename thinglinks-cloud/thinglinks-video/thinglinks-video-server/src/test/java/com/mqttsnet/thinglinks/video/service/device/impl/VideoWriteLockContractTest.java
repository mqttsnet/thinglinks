package com.mqttsnet.thinglinks.video.service.device.impl;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoWriteLockContractTest {

    @Test
    void deviceConfigWritersShareTenantScopedRawLockKeyWithLongEnoughLease() throws Exception {
        Method builder = assertDoesNotThrow(() -> VideoLockKeyBuilder.class.getMethod(
                "forDeviceConfigWrite", long.class, String.class));
        CacheKey patchKey = (CacheKey) builder.invoke(null, 1001L, "34020000001110000001");
        CacheKey finalizeKey = (CacheKey) builder.invoke(null, 1001L, "34020000001110000001");
        CacheKey anotherTenant = (CacheKey) builder.invoke(null, 1002L, "34020000001110000001");

        assertEquals(patchKey.getKey(), finalizeKey.getKey());
        assertNotEquals(patchKey.getKey(), anotherTenant.getKey());
        assertTrue(patchKey.getKey().contains("1001"));
        assertTrue(patchKey.getExpire().toSeconds() > 30,
                "Catalog finalization can update many channels, so its lease must exceed the ordinary 30s lock");
    }

    @Test
    void deviceManagerExposesCurrentRowForUpdateAndMapperXmlUsesBaseResultMap() throws Exception {
        assertDoesNotThrow(() -> VideoDeviceManager.class.getMethod(
                "getOneByDeviceIdentificationForUpdate", String.class));

        String mapperXml;
        try (var input = getClass().getResourceAsStream("/mapper_video/base/VideoDeviceMapper.xml")) {
            assertNotNull(input, "VideoDeviceMapper.xml must be packaged in the test classpath");
            mapperXml = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(mapperXml.contains("id=\"selectOneByDeviceIdentificationForUpdate\""));
        assertTrue(mapperXml.contains("resultMap=\"BaseResultMap\""));
        assertTrue(mapperXml.matches("(?s).*device_identification\\s*=\\s*#\\{deviceIdentification}.*deleted\\s*=\\s*0.*FOR\\s+UPDATE.*"));
        assertTrue(mapperXml.matches("(?s).*column=\"auth_secret\"[^>]*typeHandler=\"com\\.mqttsnet\\.basic\\.mybatis\\.typehandler\\.EncryptTypeHandler\".*"),
                "FOR UPDATE must decode auth_secret with the entity's EncryptTypeHandler");
        assertTrue(mapperXml.matches("(?s).*column=\"protocol_config\"[^>]*typeHandler=\"com\\.baomidou\\.mybatisplus\\.extension\\.handlers\\.Fastjson2TypeHandler\".*"),
                "FOR UPDATE must decode protocol_config with the entity's Fastjson2TypeHandler");
    }

    @Test
    void unsafeFullColumnUpdateIsExplicitlyOverriddenByDeviceService() {
        assertDoesNotThrow(() -> VideoDeviceServiceImpl.class.getDeclaredMethod("updateAllById", Object.class));
    }

    @Test
    void transactionExecutorUsesTenantDatasourceAndRequiredTransaction() throws Exception {
        DS dataSource = VideoWriteTransactionExecutor.class.getAnnotation(DS.class);
        assertNotNull(dataSource);
        assertEquals(DsConstant.BASE_TENANT, dataSource.value());

        Method required = VideoWriteTransactionExecutor.class.getMethod("required", Supplier.class);
        Transactional transactional = required.getAnnotation(Transactional.class);
        assertNotNull(transactional);
        assertEquals(Propagation.REQUIRED, transactional.propagation());
        assertEquals(Exception.class, transactional.rollbackFor()[0]);
    }
}
