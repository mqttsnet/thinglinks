package com.mqttsnet.thinglinks.datascope.provider;

import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.datascope.model.DataFieldProperty;

import java.util.Collections;
import java.util.List;

/**
 * @author mqttsnet
 * @date 2022/1/9 23:28
 */
public interface DataScopeProvider {
    /**
     * 查询数据字段
     *
     * @param fsp fsp
     * @return java.util.List<com.mqttsnet.thinglinks.datascope.model.DataFieldProperty>
     * @author mqttsnet
     * @date 2022/10/28 4:41 PM
     * @create [2022/10/28 4:41 PM ] [mqttsnet] [初始创建]
     */
    List<DataFieldProperty> findDataFieldProperty(List<DataFieldProperty> fsp);

    /**
     * 只看本人创建的数据。
     */
    static List<DataFieldProperty> self(List<DataFieldProperty> fsp) {
        return where(fsp, SuperEntity.CREATED_BY_FIELD, Collections.singletonList(ContextUtil.getUserId()));
    }

    /**
     * 按创建机构过滤。查不到员工所属机构(未设置主部门)时退回只看本人数据：
     * 返回空列表会让拦截器一个条件都不拼，等于放开全部数据。
     */
    static List<DataFieldProperty> byOrg(List<DataFieldProperty> fsp, List<Long> orgIds) {
        return CollUtil.isEmpty(orgIds) ? self(fsp) : where(fsp, SuperEntity.CREATED_ORG_ID_FIELD, orgIds);
    }

    private static List<DataFieldProperty> where(List<DataFieldProperty> fsp, String field, List<Long> values) {
        fsp.forEach(item -> {
            item.setField(field);
            item.setValues(values);
        });
        return fsp;
    }
}
