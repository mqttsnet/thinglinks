package com.mqttsnet.thinglinks.ai.tool.platform.org;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.OrgTreeResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 组织是「按组织选人」的入口，两件事要钉住：<b>层级信息不能丢</b>（parentId/treeGrade），
 * 以及<b>空组织的员工数必须是 0 不是 null</b>——「这个部门没人」是有效结论。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class OrgTreeToolTest {

    private BaseEmployeeFacade facade;
    private OrgTreeTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(BaseEmployeeFacade.class);
        tool = new OrgTreeTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static BaseOrgMcpResultVO org(Long id, Long parentId, int grade, long count) {
        return BaseOrgMcpResultVO.builder()
                .orgId(id).name("组织" + id).shortName("O" + id)
                .type("20").typeDesc("部门")
                .parentId(parentId).treeGrade(grade)
                .state(Boolean.TRUE).employeeCount(count)
                .build();
    }

    private void orgsReturned(BaseOrgMcpResultVO... orgs) {
        when(facade.listOrgsByNorthbound(any(), any(), any(), any())).thenReturn(R.success(List.of(orgs)));
    }

    @Test
    void 正常返回组织与类型名称() {
        orgsReturned(org(10L, 0L, 1, 5L));

        OrgTreeResultVO result = tool.listOrgs(null, null, null, null);

        assertEquals(1, result.getTotal());
        OrgTreeResultVO.Org first = result.getOrgs().get(0);
        assertEquals(10L, first.getOrgId());
        assertEquals("部门", first.getTypeDesc(), "类型要给名称，模型读不懂 10/20");
        assertEquals(5L, first.getEmployeeCount());
    }

    @Test
    void 层级信息原样带出() {
        orgsReturned(org(10L, 0L, 1, 3L), org(11L, 10L, 2, 2L));

        List<OrgTreeResultVO.Org> orgs = tool.listOrgs(null, null, null, null).getOrgs();

        assertEquals(0L, orgs.get(0).getParentId(), "顶层 parentId 为 0");
        assertEquals(1, orgs.get(0).getTreeGrade());
        assertEquals(10L, orgs.get(1).getParentId(), "子组织要指回父组织");
        assertEquals(2, orgs.get(1).getTreeGrade());
    }

    @Test
    void 空组织员工数是零不是null() {
        orgsReturned(org(10L, 0L, 1, 0L));

        assertEquals(0L, tool.listOrgs(null, null, null, null).getOrgs().get(0).getEmployeeCount());
    }

    @Test
    void 超出上限时截断并置标记() {
        orgsReturned(org(1L, 0L, 1, 1L), org(2L, 0L, 1, 1L), org(3L, 0L, 1, 1L));

        OrgTreeResultVO result = tool.listOrgs(null, null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated());
    }

    @Test
    void 上限被收敛到硬上限() {
        orgsReturned(org(1L, 0L, 1, 1L));

        tool.listOrgs(null, null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listOrgsByNorthbound(any(), any(), any(), limit.capture());
        assertEquals(200, limit.getValue());
    }

    /**
     * 组织名未加密，这个筛选是真的会生效的——必须原样透到下游，不能像设备名那样被丢掉。
     */
    @Test
    void 名称关键字透给下游并回显() {
        orgsReturned(org(1L, 0L, 1, 1L));

        OrgTreeResultVO result = tool.listOrgs("20", "研发", null, null);

        verify(facade).listOrgsByNorthbound("20", "研发", null, 50);
        assertEquals("研发", result.getName());
        assertEquals("20", result.getType());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listOrgsByNorthbound(any(), any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listOrgs(null, null, null, null));
    }

    @Test
    void 空清单不报错() {
        when(facade.listOrgsByNorthbound(any(), any(), any(), any())).thenReturn(R.success(null));

        OrgTreeResultVO result = tool.listOrgs(null, null, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getOrgs().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listOrgs(null, null, null, null));
    }
}
