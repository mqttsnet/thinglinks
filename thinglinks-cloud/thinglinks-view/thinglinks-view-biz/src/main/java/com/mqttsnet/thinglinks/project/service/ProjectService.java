package com.mqttsnet.thinglinks.project.service;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.project.entity.Project;
import com.mqttsnet.thinglinks.project.vo.result.ProjectDetailsResultVO;
import com.mqttsnet.thinglinks.project.vo.save.ProjectSaveVO;
import com.mqttsnet.thinglinks.project.vo.update.ProjectUpdateVO;


/**
 * <p>
 * 业务接口
 * 可视化项目表
 * </p>
 *
 * @author mqttsnet
 * @date 2023-05-17 13:47:04
 * @create [2023-05-17 13:47:04] [mqttsnet]
 */
public interface ProjectService extends SuperService<Long, Project> {


    /**
     * 保存项目
     *
     * @param saveVO 保存参数
     * @return {@link R}<{@link ProjectSaveVO}>
     */
    ProjectSaveVO saveVO(ProjectSaveVO saveVO);


    /**
     * 更新项目
     *
     * @param updateVO 保存参数
     * @return {@link ProjectSaveVO}
     */
    ProjectUpdateVO updateProject(ProjectUpdateVO updateVO);


    /**
     * 更新项目状态
     *
     * @param projectId     id
     * @param projectStatus 状态
     * @return {@link Boolean} true:更新成功
     */
    Boolean updateProjectStatus(Long projectId, Integer projectStatus);


    /**
     * 删除项目
     *
     * @param id id
     * @return {@link Boolean}
     */
    Boolean deleteProject(Long id);

    /**
     * 根据项目标识获取项目详情
     *
     * @param projectIdentification 项目标识
     * @return {@link ProjectDetailsResultVO} 项目详情
     */
    /**
     * 按项目标识取项目，<b>含 content 大字段</b>。
     *
     * <p>不能用通用查询代替：{@code Project.content} 标了 {@code @TableField(select = false)}，
     * 走 wrapper 查出来的对象 content 恒为 null，且不报错——调用方只会以为这个大屏是空的。
     *
     * @param projectIdentification 项目标识
     * @return 项目；不存在时返回 {@code null}
     */
    Project getByProjectIdentification(String projectIdentification);

    ProjectDetailsResultVO getProjectDetailsByProjectIdentification(String projectIdentification);
}


