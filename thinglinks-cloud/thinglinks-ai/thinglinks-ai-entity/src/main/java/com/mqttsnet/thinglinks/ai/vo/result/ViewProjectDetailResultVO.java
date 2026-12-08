package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 可视化大屏项目详情：元信息 + 画布结构摘要
 * </p>
 * <b>画布 JSON 原文不在这里</b>，它通常有 5 万~10 万字符且绝大部分是坐标与配色。
 * 这里给的是从中解析出来的结构：画布尺寸、组件构成、各组件配的数据源。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ViewProjectDetailResultVO", description = "可视化大屏项目详情")
public class ViewProjectDetailResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "项目标识")
    private String projectIdentification;

    @Schema(description = "项目名称")
    private String projectName;

    @Schema(description = "状态中文：已发布 / 未发布。未发布的大屏对外不可访问")
    private String statusDesc;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "创建时间")
    private LocalDateTime createdTime;

    @Schema(description = "最后修改时间")
    private LocalDateTime updatedTime;

    @Schema(description = "画布宽度（像素）")
    private Integer canvasWidth;

    @Schema(description = "画布高度（像素）")
    private Integer canvasHeight;

    @Schema(description = "画布主题")
    private String canvasTheme;

    @Schema(description = "组件总数，已递归展开组件分组")
    private Integer componentCount;

    @Schema(description = "全局请求前缀；组件的 requestUrl 是相对路径时要拼上它才是真实地址。前缀指向外部域名就说明这个大屏在拉第三方系统的数据")
    private String requestOriginUrl;

    @Schema(description = "画布是否解析成功；为 false 时画布相关字段无意义，<b>不代表这个大屏是空的</b>")
    private Boolean canvasParsed;

    @Schema(description = "组件按类别的数量分布，如 边框×8、折线图×3")
    private List<ComponentGroup> componentGroups;

    @Schema(description = "配了数据源的组件；画布不存设备绑定，数据都从这些接口/SQL 来")
    private List<DataSource> dataSources;

    @Schema(description = "数据源清单是否被条数上限截断")
    private Boolean dataSourcesTruncated;

    /**
     * 一类组件的数量
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ViewProjectDetailResultVO.ComponentGroup", description = "组件类别分布")
    public static class ComponentGroup implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "类别名称，如 边框 / 折线图 / 文本")
        private String categoryName;

        @Schema(description = "该类别的组件数量")
        private Integer count;
    }

    /**
     * 一个组件的数据源
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ViewProjectDetailResultVO.DataSource", description = "组件数据源")
    public static class DataSource implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "组件标题，即大屏上这块图表的名字")
        private String componentTitle;

        @Schema(description = "组件类别")
        private String categoryName;

        @Schema(description = "数据源类型：静态数据 / 接口 / 数据池。判别数据源看这个，不要看 requestUrl 是否为空")
        private String dataSourceType;

        @Schema(description = "为 true 表示组件选了接口数据源却没填地址，这个图表拉不到数据——「这个图为什么没数据」的常见答案")
        private Boolean requestUrlMissing;

        @Schema(description = "数据接口地址，可能是相对路径，要配合顶层 requestOriginUrl 看；SQL 型数据源时为空")
        private String requestUrl;

        @Schema(description = "HTTP 方法")
        private String requestHttpType;

        /**
         * <b>生效的</b>轮询间隔，已应用「组件没配就继承全局」的规则。
         * 为空才表示真的不轮询（组件与全局都没配）。
         */
        @Schema(description = "生效的轮询间隔，已含继承全局的结果；为空才是真的不轮询")
        private Integer requestInterval;

        @Schema(description = "生效的轮询间隔单位：second / minute / hour / day")
        private String requestIntervalUnit;

        @Schema(description = "该间隔是否继承自画布全局配置，而非组件自己配的")
        private Boolean intervalFromGlobal;

        @Schema(description = "SQL 型数据源的语句（可能被截断）；接口型数据源时为空")
        private String sql;
    }
}
