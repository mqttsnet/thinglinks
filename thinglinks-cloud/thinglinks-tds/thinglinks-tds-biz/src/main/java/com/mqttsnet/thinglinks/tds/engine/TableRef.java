package com.mqttsnet.thinglinks.tds.engine;

/**
 * 「查哪张表、哪台设备」的引擎中立表达，由 {@code SubTableResolver} 产出。
 *
 * <p>只有 TDengine 把子表物化成真实的表，CH / IoTDB 都是「宽表 + 设备标识过滤」，
 * 而子表名不足以定位宽表，必须先解析。
 *
 * @author mqttsnet
 */
public record TableRef(String subTableName, String superTableName, String deviceIdentification) {

    /**
     * 物理子表引擎用：子表名就是可直接寻址的表名。
     */
    public static TableRef ofPhysical(String subTableName) {
        return new TableRef(subTableName, null, null);
    }

    /**
     * 逻辑子表引擎用：宽表 + 设备标识。
     */
    public static TableRef ofLogical(String subTableName, String superTableName, String deviceIdentification) {
        return new TableRef(subTableName, superTableName, deviceIdentification);
    }

    /**
     * 实际要 FROM 的表名。物理子表引擎是子表名本身，逻辑子表引擎是宽表名。
     */
    public String targetTable() {
        return superTableName == null ? subTableName : superTableName;
    }

    /**
     * 是否需要按设备标识过滤（逻辑子表引擎才需要）。
     */
    public boolean requiresDeviceFilter() {
        return deviceIdentification != null;
    }
}
