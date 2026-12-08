package com.mqttsnet.thinglinks.datascope.provider;

import com.mqttsnet.thinglinks.datascope.model.DataFieldProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 个人的数据
 *
 * @author mqttsnet
 * @date 2022/1/9 23:29
 */
@Component("DATA_SCOPE_06")
public class SelfDataScopeProviderImpl implements DataScopeProvider {

    @Override
    public List<DataFieldProperty> findDataFieldProperty(List<DataFieldProperty> fsp) {
        return DataScopeProvider.self(fsp);
    }
}
