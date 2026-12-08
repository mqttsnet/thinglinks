package com.mqttsnet.basic.tds.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.FieldsVO;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 处理超级表和子表
 */
@Slf4j
public class TdsUtils {

    // 创建一个静态集合
    private static List<FieldsVO> defaultList;
    private static List<FieldsVO> defaultTagList;


    // 静态代码块，在类加载时只执行一次
    static {
        // 预置必备字段
        defaultList = new ArrayList<>();
        defaultTagList = new ArrayList<>();
        defaultList.add(new FieldsVO("ts", TdDataTypeEnum.TIMESTAMP.getDataType()));
        defaultList.add(new FieldsVO("event_time", TdDataTypeEnum.TIMESTAMP.getDataType()));
        // 标签列名统一取常量：ClickHouse 与 IoTDB 的 INSERT 必须写列名，与建表不一致即「列不存在」
        defaultTagList.add(new FieldsVO(TdsConstants.DEVICE_IDENTIFICATION, TdDataTypeEnum.BINARY.getDataType(), 64));
    }


    /**
     * 处理超级表
     *
     * @param obj
     * @return
     */
    public static Map<String, SuperTableDTO> handleSuperTable(JSONObject obj) {
        Map<String, SuperTableDTO> superTableDtoHashMap = new HashMap<>();
        if (Objects.isNull(obj)) {
            return superTableDtoHashMap;
        }
        // 产品标识
        String productIdentification = Optional.ofNullable(obj.getStr("productIdentification"))
                .orElseThrow(() -> new BizException("productIdentification cannot be null"));

        // 产品类型
        String productType = Optional.ofNullable(obj.getStr("productType")).orElseThrow(() -> new BizException("productType cannot be null"));

        // 获取服务
        List<JSONObject> serviceList = Optional.ofNullable(obj.getBeanList("serviceList", JSONObject.class))
                .orElseThrow(() -> new BizException("serviceList cannot be null"));

        for (int i = 0; i < serviceList.size(); i++) {
            // 获取每个服务信息
            JSONObject serviceObject = Optional.ofNullable(serviceList.get(i)).orElseThrow(() -> new BizException("serviceObject cannot be null"));
            // 获取服务编码
            String serviceCode = Optional.ofNullable(serviceObject.getStr("serviceCode")).orElseThrow(() -> new BizException("serviceCode cannot be null"));
            // 超级表名称
            String superTableName = superTableName(productType, productIdentification, serviceCode);
            // 获取服务属性
            List<JSONObject> propertyList = Optional.ofNullable(serviceObject.getBeanList("propertyList", JSONObject.class))
                    .orElseThrow(() -> new BizException("propertyList cannot be null"));
            // 定义字段结构
            List<FieldsVO> schemaFieldsVOList = BeanUtil.copyToList(defaultList, FieldsVO.class);
            FieldsVO fieldsVo = null;
            for (int j = 0; j < propertyList.size(); j++) {
                JSONObject serviceData = propertyList.get(j);
                fieldsVo = new FieldsVO();
                fieldsVo.setFieldName(serviceData.getStr("propertyCode"));
                // 变长类型才需要长度，定长类型不带 —— 由类型自身的 quoted 决定，
                // 不再维护一份硬编码的排除清单：新增类型只要在枚举里声明 quoted，所有引擎自动正确
                TdDataTypeEnum tdType = TdDataTypeEnum.valueOfByDataType(serviceData.getStr("datatype"));
                fieldsVo.setDataType(tdType.getDataType());
                if (tdType.isQuoted()) {
                    fieldsVo.setSize(serviceData.getInt("maxlength"));
                }
                schemaFieldsVOList.add(fieldsVo);
            }
            // tags
            List<FieldsVO> tagsSchemaFieldsVOList = BeanUtil.copyToList(defaultTagList, FieldsVO.class);
            SuperTableDTO superTableDto = new SuperTableDTO(FieldsVO.toFieldsList(schemaFieldsVOList),
                    FieldsVO.toFieldsList(tagsSchemaFieldsVOList), null, null, superTableName);
            superTableDtoHashMap.put(superTableName, superTableDto);
        }
        return superTableDtoHashMap;
    }

    /**
     * 处理子表
     *
     * @param obj
     * @return
     */
    public static Map<String, TableDTO> handleSubTable(JSONObject obj) {
        Map<String, TableDTO> tableDtoMap = new HashMap<>();
        if (Objects.isNull(obj)) {
            return tableDtoMap;
        }
        // 产品标识
        String productIdentification = Optional.ofNullable(obj.getStr("productIdentification"))
                .orElseThrow(() -> new BizException("productIdentification cannot be null"));
        // 产品类型
        String productType = Optional.ofNullable(obj.getStr("productType")).orElseThrow(() -> new BizException("productType cannot be null"));
        // 设备标识集合
        List<String> deviceList = Optional.ofNullable(obj.getBeanList("devices", String.class)).orElseThrow(() -> new BizException("devices cannot be null"));
        // 获取服务集合
        List<String> serviceList = Optional.ofNullable(obj.getBeanList("serviceList", String.class))
                .orElseThrow(() -> new BizException("serviceList cannot be null"));
        for (int i = 0; i < serviceList.size(); i++) {
            // 获取每个服务信息
            String serviceStr = serviceList.get(i);
            // 超级表名称
            String superTableName = superTableName(productType, productIdentification, serviceStr);
            Fields fields;
            TableDTO tableDto;
            for (int j = 0; j < deviceList.size(); j++) {
                // 获取每个设备
                String deviceStr = deviceList.get(j);
                // 子表名称
                String subTableName = subTableName(superTableName, deviceStr);
                // Tag的处理：名称与类型必须与建表时的 defaultTagList 一致，
                // 只给值不给名在 ClickHouse / IoTDB 上无法拼出 INSERT 的列清单
                List<Fields> tagsFieldValues = new ArrayList<>();
                fields = new Fields();
                fields.setFieldName(TdsConstants.DEVICE_IDENTIFICATION);
                fields.setDataType(TdDataTypeEnum.BINARY);
                fields.setSize(64);
                fields.setFieldValue(deviceStr);
                tagsFieldValues.add(fields);
                // 子实体
                tableDto = new TableDTO();
                tableDto.setTableName(subTableName);
                tableDto.setSuperTableName(superTableName);
                tableDto.setTagsFieldValues(tagsFieldValues);
                tableDtoMap.put(subTableName, tableDto);
            }
        }
        return tableDtoMap;
    }

    /**
     * 处理产品服务定义
     *
     * @param o
     * @return
     */
    public static String handleProductService(Object o) {
        JSONObject jsonObject = JSONUtil.parseObj(o);
        String productType = jsonObject.getStr("productType");
        String productIdentification = jsonObject.getStr("productIdentification");
        String serviceCode = jsonObject.getStr("serviceCode");
        return superTableName(productType, productIdentification, serviceCode);
    }

    /**
     * 处理产品属性定义
     *
     * @param o
     * @return
     */
    public static Map<String, Fields> handleProductProperty(Object o) {
        JSONObject jsonObject = JSONUtil.parseObj(o);
        String productType = jsonObject.getStr("productType");
        String productIdentification = jsonObject.getStr("productIdentification");
        String serviceCode = jsonObject.getStr("serviceCode");
        Map<String, Fields> map = new HashMap<>(5);
        FieldsVO fieldsVo = new FieldsVO();
        fieldsVo.setFieldName(jsonObject.getStr("propertyCode"));
        TdDataTypeEnum tdType = TdDataTypeEnum.valueOfByDataType(jsonObject.getStr("datatype"));
        fieldsVo.setDataType(tdType.getDataType());
        if (tdType.isQuoted()) {
            fieldsVo.setSize(jsonObject.getInt("maxlength"));
        }
        map.put(superTableName(productType, productIdentification, serviceCode), FieldsVO.toFields(fieldsVo));
        return map;
    }


    /**
     * 拼接超级表名称（<b>无版本号，已废弃</b>）。
     *
     * <p>发布编排建表时用的一直是带版本号的四段命名，库里<b>只存在带版本的超表</b>；
     * 落到这个三段命名必然拼出一张不存在的表 —— 写入报表不存在、查询静默返回空。
     * 保留仅为兼容可能的存量调用，新代码一律用带版本号的命名。
     *
     * @param productType           产品类型
     * @param productIdentification 产品标识
     * @param serviceCode           服务码
     * @return 无版本号的超级表名
     * @deprecated 改用带版本号的四段命名
     */
    @Deprecated
    public static String superTableName(String productType, String productIdentification, String serviceCode) {
        StringBuilder tableNameBuilder = new StringBuilder();
        tableNameBuilder.append(productType)
                .append(ContextConstants.UNDERLINE)
                .append(productIdentification)
                .append(ContextConstants.UNDERLINE)
                .append(serviceCode);
        return tableNameBuilder.toString();
    }

    /**
     * 拼接子表名称
     *
     * @param superTableName
     * @param deviceIdentificaiton
     * @return
     */
    public static String subTableName(String superTableName, String deviceIdentificaiton) {
        return superTableName + "_" + deviceIdentificaiton;
    }


}




