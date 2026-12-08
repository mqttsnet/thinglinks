package com.mqttsnet.thinglinks.anyuser.controller;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.project.enumeration.ProjectStatusEnum;
import com.mqttsnet.thinglinks.project.service.ProjectService;
import com.mqttsnet.thinglinks.project.vo.result.ProjectDetailsResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicProjectShareTest {
    private final ProjectService service = mock(ProjectService.class);
    private final ProjectAnyUserController controller = new ProjectAnyUserController(service);

    @AfterEach
    void clearRequestContext() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void draftCannotBeOpenedThroughTheShareLink() {
        when(service.getProjectDetailsByProjectIdentification("panel")).thenReturn(
                ProjectDetailsResultVO.builder().status(ProjectStatusEnum.UNPUNISHED.getValue()).build());
        assertThrows(BizException.class, () -> controller.getProjectDetails(34L, "panel"));
    }

    @Test
    void publishedLinkReturnsCanvasAndDisplayFieldsForItsTenant() {
        String canvas = "{\"componentList\":[]}";
        var source = ProjectDetailsResultVO.builder().id(71L).projectIdentification("panel")
                .projectName("仪表盘").status(ProjectStatusEnum.PUNISHED.getValue())
                .content(canvas).indexImageId("cover").remark("内部备注").build();
        source.setCreatedBy(81L);
        source.setEchoMap(Map.of("createdBy", "内部用户"));
        when(service.getProjectDetailsByProjectIdentification("panel")).thenAnswer(invocation -> {
            assertEquals(34L, ContextUtil.getTenantId());
            return source;
        });
        var result = controller.getProjectDetails(34L, "panel").getData();
        var json = new ObjectMapper().valueToTree(result);
        assertEquals(Set.of("id", "projectIdentification", "projectName", "status", "indexImageId", "content"),
                Set.copyOf(json.propertyNames()));
        assertEquals(71L, json.get("id").longValue());
        assertEquals("panel", json.get("projectIdentification").asString());
        assertEquals("仪表盘", json.get("projectName").asString());
        assertEquals(1, json.get("status").intValue());
        assertEquals("cover", json.get("indexImageId").asString());
        assertEquals(canvas, json.get("content").asString());
    }
}
