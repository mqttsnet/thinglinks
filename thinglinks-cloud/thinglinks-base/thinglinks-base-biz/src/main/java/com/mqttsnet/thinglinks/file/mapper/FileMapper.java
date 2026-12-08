package com.mqttsnet.thinglinks.file.mapper;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.file.entity.File;
import com.mqttsnet.thinglinks.file.vo.result.FileResultVO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * <p>
 * Mapper 接口
 * 增量文件上传日志
 * </p>
 *
 * @author mqttsnet
 * @date 2021-06-30
 * @create [2021-06-30] [mqttsnet] [初始创建]
 */
@Repository
public interface FileMapper extends SuperMapper<File> {
    /**
     * 查询附件信息
     * @param bizId 业务id
     * @param bizType 业务类型
     * @return
     */
    @Select("select f.* from com_file f left join com_appendix a on f.id = a.id where a.biz_id = #{bizId} and a.biz_type = #{bizType}")
    List<FileResultVO> listByBizIdAndBizType(@Param("bizId") Long bizId, @Param("bizType") String bizType);
}
