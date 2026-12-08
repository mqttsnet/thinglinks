package com.mqttsnet.thinglinks.datascope.provider;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.datascope.model.DataFieldProperty;
import com.mqttsnet.thinglinks.datascope.service.OrgHelperService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 本单位
 *
 * @author mqttsnet
 * @date 2022/1/9 23:29
 */
@RequiredArgsConstructor
@Component("DATA_SCOPE_03")
public class CompanyDataScopeProviderImpl implements DataScopeProvider {

    private final OrgHelperService orgHelperService;

    @Override
    public List<DataFieldProperty> findDataFieldProperty(List<DataFieldProperty> fsp) {
        Long companyId = orgHelperService.getMainCompanyIdByEmployeeId(ContextUtil.getEmployeeId());
        return DataScopeProvider.byOrg(fsp, Optional.ofNullable(companyId).map(List::of).orElseGet(List::of));
    }
}
