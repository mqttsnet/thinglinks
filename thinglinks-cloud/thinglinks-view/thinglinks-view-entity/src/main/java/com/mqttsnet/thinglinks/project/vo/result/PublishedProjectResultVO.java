package com.mqttsnet.thinglinks.project.vo.result;

/** 公开分享页所需的画布与展示信息。 */
public record PublishedProjectResultVO(Long id, String projectIdentification, String projectName,
                                       Integer status, String indexImageId, String content) {
    public static PublishedProjectResultVO from(ProjectDetailsResultVO project) {
        return new PublishedProjectResultVO(project.getId(), project.getProjectIdentification(),
                project.getProjectName(), project.getStatus(), project.getIndexImageId(), project.getContent());
    }
}
