package com.mqttsnet.thinglinks.video.mapper.media;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

/**
 * <p>
 * Mapper 接口
 * 流媒体服务器信息表
 * </p>
 *
 * @author mqttsnet
 * @date 2024-07-03 17:56:38
 * @create [2024-07-03 17:56:38] [mqttsnet]
 */
@Repository
public interface VideoMediaServerMapper extends SuperMapper<VideoMediaServer> {


    /**
     * 按流媒体标识精确读取归属行（凭证刷新等场景只需要这几列）。
     * 只绕开租户行拦截器，动态数据源路由保持原样。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
            SELECT id, media_identification, created_org_id, type, secret, deleted
            FROM video_media_server
            WHERE media_identification = #{mediaIdentification}
              AND deleted = 0
            """)
    VideoMediaServer selectOwnerByMediaIdentification(
            @Param("mediaIdentification") String mediaIdentification);
}
