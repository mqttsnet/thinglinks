package com.gitee.sop.gateway.util;

import tools.jackson.core.JacksonException;
import tools.jackson.dataformat.xml.XmlMapper;

/**
 * @author 六如
 */
public class XmlUtil {

    private static final XmlMapper XML_MAPPER = new XmlMapper();


    public static String toXml(Object object) throws JacksonException {
        return XML_MAPPER.writeValueAsString(object);
    }

}
