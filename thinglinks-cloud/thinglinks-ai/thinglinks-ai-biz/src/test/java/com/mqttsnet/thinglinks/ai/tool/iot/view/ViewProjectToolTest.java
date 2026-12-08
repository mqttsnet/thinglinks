package com.mqttsnet.thinglinks.ai.tool.iot.view;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.ViewProjectDetailResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.ViewProjectsResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import com.mqttsnet.thinglinks.view.facade.ViewProjectMcpFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 大屏工具。风险不在取不到数，而在把「解析不了」讲成「大屏是空的」、
 * 把「取满上限」讲成「一共就这么多」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class ViewProjectToolTest {

    private static final String PROJECT_ID = "7151412907503616";

    private ViewProjectMcpFacade facade;
    private ViewProjectTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(ViewProjectMcpFacade.class);
        tool = new ViewProjectTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static ViewProjectMcpResultVO item(int index) {
        return item(index, null);
    }

    private static ViewProjectMcpResultVO item(int index, Long total) {
        return ViewProjectMcpResultVO.builder()
                .projectIdentification("id-" + index)
                .projectName("大屏-" + index)
                .status(1).statusDesc("已发布")
                .total(total)
                .build();
    }

    @Test
    void 正常返回清单() {
        when(facade.listProjects(any(), any(), any()))
                .thenReturn(R.success(List.of(item(1), item(2))));

        ViewProjectsResultVO result = tool.listProjects(null, null, 20);

        assertEquals(2, result.getTotal());
        assertEquals(Boolean.FALSE, result.getTruncated());
        assertEquals("已发布", result.getProjects().get(0).getStatusDesc());
    }

    /**
     * 截断判断改用下游分页的真实 total，而不是「多取一条」。
     * 分页本就打了一次 count，用它的结果能回答「一共多少个」——
     * 只说「返回 20 个、也许还有更多」的话，用户问「总共几个大屏」就答不了。
     */
    @Test
    void 截断时给出符合条件的真实总数() {
        when(facade.listProjects(any(), any(), any()))
                .thenReturn(R.success(IntStream.rangeClosed(1, 20).mapToObj(i -> item(i, 47L)).toList()));

        ViewProjectsResultVO result = tool.listProjects(null, null, 20);

        assertEquals(20, result.getTotal(), "本次返回条数");
        assertEquals(47L, result.getMatched(), "符合条件的总数没带出来，「一共多少个」就答不了");
        assertEquals(Boolean.TRUE, result.getTruncated());
    }

    /** 没截断时 matched 与返回条数一致 */
    @Test
    void 未截断时总数等于返回条数() {
        when(facade.listProjects(any(), any(), any()))
                .thenReturn(R.success(List.of(item(1, 2L), item(2, 2L))));

        ViewProjectsResultVO result = tool.listProjects(null, null, 20);

        assertEquals(2, result.getTotal());
        assertEquals(2L, result.getMatched());
        assertEquals(Boolean.FALSE, result.getTruncated());
    }

    @Test
    void 下游超时报成可重试而不是查无数据() {
        when(facade.listProjects(any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.listProjects(null, null, 20));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 详情正常返回画布摘要() {
        when(facade.getProjectDetail(PROJECT_ID)).thenReturn(R.success(
                ViewProjectDetailMcpResultVO.builder()
                        .projectIdentification(PROJECT_ID).projectName("一览图")
                        .statusDesc("已发布").canvasParsed(true)
                        .canvasWidth(2560).canvasHeight(1440).componentCount(39)
                        .componentGroups(List.of(ViewProjectDetailMcpResultVO.ComponentGroup.builder()
                                .categoryName("边框").count(8).build()))
                        .dataSources(List.of(ViewProjectDetailMcpResultVO.DataSource.builder()
                                .componentTitle("设备在线率").requestUrl("/api/device/online").build()))
                        .dataSourcesTruncated(false)
                        .build()));

        ViewProjectDetailResultVO result = tool.getProject(PROJECT_ID);

        assertEquals(39, result.getComponentCount());
        assertEquals(2560, result.getCanvasWidth());
        assertEquals("边框", result.getComponentGroups().get(0).getCategoryName());
        assertEquals("/api/device/online", result.getDataSources().get(0).getRequestUrl());
    }

    /**
     * 画布解析失败要如实传出去。吞掉这个标记的话，模型会把「解析不了」讲成
     * 「这个大屏上什么都没有」——一句完全站得住脚、但与事实相反的回答。
     */
    @Test
    void 画布解析失败的标记如实传出() {
        when(facade.getProjectDetail(PROJECT_ID)).thenReturn(R.success(
                ViewProjectDetailMcpResultVO.builder()
                        .projectIdentification(PROJECT_ID).projectName("一览图")
                        .canvasParsed(false).componentCount(0)
                        .componentGroups(List.of()).dataSources(List.of())
                        .build()));

        ViewProjectDetailResultVO result = tool.getProject(PROJECT_ID);

        assertEquals(Boolean.FALSE, result.getCanvasParsed());
        assertEquals("一览图", result.getProjectName(), "画布坏了不该影响项目元信息");
    }

    /**
     * 项目不存在时报错要给出下一步。返回空对象的话模型只会说「这个大屏没有内容」。
     */
    @Test
    void 项目不存在时报错指向清单工具() {
        when(facade.getProjectDetail(PROJECT_ID)).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class, () -> tool.getProject(PROJECT_ID));

        assertTrue(e.getMessage().contains("list_view_projects"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 项目标识为空时直接报错不调下游() {
        assertThrows(ArgumentException.class, () -> tool.getProject(""));
        verify(facade, never()).getProjectDetail(anyString());
    }
}
