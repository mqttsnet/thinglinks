package com.mqttsnet.basic.interfaces.echo;

/**
 * @author mqttsnet
 * @date 2021/9/12 12:03
 */
public interface EchoService {
    /**
     * 回显数据的3个步骤：（出现回显失败时，认真debug该方法）
     * <p>
     * 1. parse: 通过反射将obj的字段上标记了 @Echo 注解的字段解析出来, 封装到typeMap中
     * 2. load: 依次查询待回显的数据
     * 3. write: 将查询出来的结果 反射或put 到obj的 字段或echoMap 中
     * <p>
     * 注意：若对象中需要回显的字段之间出现循环引用，很可能发生异常，所以请保证不要出现循环引用！！！
     *
     * @param obj          需要回显的参数，支持 自定义对象(User)、集合(List<User>、Set<User>)、IPage
     * @param isUseCache   是否使用内存缓存
     * @param ignoreFields 忽略字段
     */
    void action(Object obj, boolean isUseCache, String... ignoreFields);

    /**
     * 回显数据的3个步骤：（出现回显失败时，认真debug该方法）
     * <p>
     * 1. parse: 通过反射将obj的字段上标记了 @Echo 注解的字段解析出来, 封装到typeMap中
     * 2. load: 依次查询待回显的数据
     * 3. write: 将查询出来的结果 反射或put 到obj的 字段或echoMap 中
     * <p>
     * 注意：若对象中需要回显的字段之间出现循环引用，很可能发生异常，所以请保证不要出现循环引用！！！
     *
     * <p>
     * 默认走缓存。是否真的命中还要看 {@code echo.guava-cache.enabled}，
     * 两道开关任一为假都直接远程查——所以只改配置不改这里是没有效果的。
     * 需要强制读最新值时显式调用 {@code action(obj, false, ignoreFields)}。
     *
     * @param obj          需要回显的参数，支持 自定义对象(User)、集合(List<User>、Set<User>)、IPage
     * @param ignoreFields 忽略字段
     */
    default void action(Object obj, String... ignoreFields) {
        this.action(obj, true, ignoreFields);
    }
}
