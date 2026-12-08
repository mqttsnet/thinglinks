package com.mqttsnet.thinglinks.ai.tool.platform.org;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.EmployeesResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 平台侧的 list_devices，风险与它同构：<b>把个人信息带出去</b>，
 * 以及<b>把截断后的一页当成公司总人数</b>。用例主要钉这两件事。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class EmployeeListToolTest {

    private BaseEmployeeFacade facade;
    private EmployeeListTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(BaseEmployeeFacade.class);
        tool = new EmployeeListTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static BaseEmployeeListMcpResultVO employee(Long id) {
        return BaseEmployeeListMcpResultVO.builder()
                .employeeId(id).realName("张三" + id)
                .positionStatus("10").positionStatusDesc("在职")
                .state(Boolean.TRUE)
                .orgIdList(List.of(100L, 200L))
                .companyId(100L).deptId(200L)
                .build();
    }

    private void employeesReturned(BaseEmployeeListMcpResultVO... employees) {
        when(facade.listEmployeesByNorthbound(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(employees)));
    }

    @Test
    void 正常返回员工与状态名称() {
        employeesReturned(employee(1L));

        EmployeesResultVO result = tool.listEmployees(null, null, null, null);

        assertEquals(1, result.getTotal());
        EmployeesResultVO.Employee first = result.getEmployees().get(0);
        assertEquals(1L, first.getEmployeeId());
        assertEquals("在职", first.getPositionStatusDesc(), "状态要给名称，模型读不懂 10/20");
        assertEquals(List.of(100L, 200L), first.getOrgIdList(), "一个人可以挂多个组织，清单不能丢");
    }

    /**
     * 源 VO 上挂着整个 SysUser（用户名/邮箱/手机/身份证全是加密列存的个人信息）。
     * 出参结构里连字段位置都不该有——有位置迟早有人去填它。
     */
    @Test
    void 出参结构里不存在任何个人联系信息() {
        Set<String> forbidden = Set.of("mobile", "email", "idcard", "username", "nickname",
                "password", "defuser");

        String leaked = Arrays.stream(EmployeesResultVO.Employee.class.getDeclaredFields())
                .map(Field::getName)
                .filter(name -> forbidden.contains(name.toLowerCase()))
                .collect(Collectors.joining(", "));

        assertEquals("", leaked, "员工的联系方式与身份证绝不能出现在发给大模型的结构里");
    }

    @Test
    void 超出上限时截断并置标记() {
        employeesReturned(employee(1L), employee(2L), employee(3L));

        EmployeesResultVO result = tool.listEmployees(null, null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated(), "截断了必须让模型知道，否则会把这一页当成公司总人数");
    }

    @Test
    void 上限被收敛到硬上限() {
        employeesReturned(employee(1L));

        tool.listEmployees(null, null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listEmployeesByNorthbound(any(), any(), any(), limit.capture());
        assertEquals(200, limit.getValue());
    }

    /**
     * 员工实名未加密，按姓名搜是真的会生效的——必须原样透到下游。
     */
    @Test
    void 姓名与组织筛选透给下游并回显() {
        employeesReturned(employee(1L));

        EmployeesResultVO result = tool.listEmployees("张", 200L, "10", null);

        verify(facade).listEmployeesByNorthbound("张", 200L, "10", 20);
        assertEquals("张", result.getRealName());
        assertEquals(200L, result.getOrgId());
        assertEquals("10", result.getPositionStatus());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listEmployeesByNorthbound(any(), any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listEmployees(null, null, null, null));
    }

    @Test
    void 空清单不报错() {
        when(facade.listEmployeesByNorthbound(any(), any(), any(), any())).thenReturn(R.success(null));

        EmployeesResultVO result = tool.listEmployees(null, null, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getEmployees().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listEmployees(null, null, null, null));
    }
}
