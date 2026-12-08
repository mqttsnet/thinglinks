package com.mqttsnet.thinglinks.datascope.provider;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.datascope.model.DataFieldProperty;
import com.mqttsnet.thinglinks.datascope.service.OrgHelperService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 本部门及子级
 *
 * @author mqttsnet
 * @date 2022/1/9 23:29
 */
@RequiredArgsConstructor
@Component("DATA_SCOPE_04")
public class DeptChildrenDataScopeProviderImpl implements DataScopeProvider {

    private final OrgHelperService orgHelperService;

    @Override
    public List<DataFieldProperty> findDataFieldProperty(List<DataFieldProperty> fsp) {
        return DataScopeProvider.byOrg(fsp, orgHelperService.findDeptAndChildrenIdByEmployeeId(ContextUtil.getEmployeeId()));
    }
}
