package com.gitee.sop.gateway.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.filter.SimplePropertyPreFilter;
import tools.jackson.core.JacksonException;
import com.gitee.sop.gateway.service.Serde;
import com.gitee.sop.gateway.util.XmlUtil;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;

import java.util.HashMap;
import java.util.Map;

/**
 * @author 六如
 */
public class SerdeImpl implements Serde {

    static JSONWriter.Context writeContext;

    /**
     * remove specify class field refer to dubbo generic invoke
     */
    private static final SimplePropertyPreFilter CLASS_NAME_PRE_FILTER = new SimplePropertyPreFilter(HashMap.class);

    static {
        CLASS_NAME_PRE_FILTER.getExcludes().add("class");
    }

    @Value("${gateway.serialize.date-format}")
    protected String dateFormat;

    @Override
    public String toJson(Object object) {
        return JSON.toJSONString(object, writeContext);
    }

    @Override
    public String toXml(Object object) {
        try {
            return XmlUtil.toXml(object);
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Map<String, Object> parseJson(String json) {
        return JSON.parseObject(json);
    }

    @PostConstruct
    public void init() {
        writeContext = new JSONWriter.Context();
        writeContext.setDateFormat(dateFormat);
        // 移除泛化调用返回class属性
        writeContext.setPropertyPreFilter(CLASS_NAME_PRE_FILTER);

        this.doInit();
    }

    protected void doInit() {

    }
}
