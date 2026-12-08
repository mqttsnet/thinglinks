package com.mqttsnet.thinglinks.video.manager.media;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.manager.media.impl.VideoMediaServerManagerImpl;
import com.mqttsnet.thinglinks.video.mapper.media.VideoMediaServerMapper;
import com.mqttsnet.thinglinks.video.service.media.impl.VideoMediaServerServiceImpl;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoMediaServerOwnerLookupTest {

    @Test
    void exactOwnerLookupBypassesOnlyTheTenantLineAndKeepsTenantDatasource() throws Exception {
        Method method = VideoMediaServerMapper.class.getMethod(
                "selectOwnerByMediaIdentification", String.class);
        InterceptorIgnore ignore = method.getAnnotation(InterceptorIgnore.class);
        Select select = method.getAnnotation(Select.class);

        assertEquals("true", ignore.tenantLine());
        assertNull(VideoMediaServerMapper.class.getAnnotation(InterceptorIgnore.class),
                "ordinary mapper methods must retain tenant-line filtering");
        String sql = String.join(" ", select.value()).replaceAll("\\s+", " ");
        assertTrue(sql.contains("WHERE media_identification = #{mediaIdentification}"));
        assertTrue(sql.contains("AND deleted = 0"));
        assertNull(method.getAnnotation(DS.class),
                "the mapper method must not override dynamic datasource routing");
        assertEquals(DsConstant.BASE_TENANT,
                VideoMediaServerServiceImpl.class.getAnnotation(DS.class).value());
    }

    @Test
    void managerDelegatesTheOwnerLookupExactly() {
        VideoMediaServerMapper mapper = mock(VideoMediaServerMapper.class);
        VideoMediaServerManagerImpl manager = new VideoMediaServerManagerImpl(mapper);
        VideoMediaServer owner = new VideoMediaServer().setMediaIdentification("zlm-a@41");
        when(mapper.selectOwnerByMediaIdentification("zlm-a@41"))
                .thenReturn(owner);

        assertSame(owner,
                manager.getOwnerByMediaIdentification("zlm-a@41"));
        verify(mapper).selectOwnerByMediaIdentification("zlm-a@41");
    }
}
