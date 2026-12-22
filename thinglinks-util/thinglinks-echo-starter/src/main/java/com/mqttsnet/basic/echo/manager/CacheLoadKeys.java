package com.mqttsnet.basic.echo.manager;

import com.google.common.base.Objects;
import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.interfaces.echo.LoadService;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import java.io.Serializable;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 封装 Echo 注解中解析出来的参数
 * <p>
 * 必须重写该类的 equals() 和 hashCode() 便于Map操作
 *
 * @author mqttsnet
 * @date 2023年02月03日18:48:29
 */
@Data
@NoArgsConstructor
@ToString
@Slf4j
public class CacheLoadKeys {

    /**
     * 执行查询任务的类
     * <p/>
     * api()  和 feign() 任选其一,  使用 api时，请填写实现类， 使用feign时，填写接口即可
     * 如： @Echo(api="userServiceImpl") 等价于 @Echo(feign=UserService.class)
     * 如： @Echo(api="userController") 等价于 @Echo(feign=UserApi.class)
     */
    private String api;

    /**
     * 动态查询值
     */
    private Set<Serializable> keys = new HashSet<>();
    private Long tenantId;
    /**
     * 请求语言，字典名称按它取对应的翻译
     */
    private String locale;
    private LoadService loadService;

    public CacheLoadKeys(Echo rf) {
        this.api = rf.api();
    }

    public CacheLoadKeys(LoadKey lk, LoadService loadService, Set<Serializable> keys) {
        this.api = lk.getApi();
        this.tenantId = ContextUtil.getTenantId();
        this.locale = ContextUtil.getLocale();
        this.loadService = loadService;
        this.keys = keys;
    }

    /**
     * <b>tenantId 必须参与相等判断。</b>字典是「平台默认 + 租户覆盖」两层：
     * {@code def_dict} 存平台文案，{@code base_dict} 存租户自己改过的，取数时后者覆盖前者。
     * 而字典键跨租户完全相同（都是 {@code LINK_DEVICE_STATUS###1} 这种字面量），
     * 只按 (api, keys) 判等的话，先查的租户会把自己的文案写进缓存，
     * 后查的租户直接命中——拿到的是别人改的叫法，且看不出错。
     *
     * <p><b>locale 同理。</b>同一个字典键在不同语言下返回不同的名称，不区分的话，
     * 先访问的人用什么语言，其他语言的用户在缓存过期前看到的就是什么语言。
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        CacheLoadKeys that = (CacheLoadKeys) o;

        boolean apiMethod = Objects.equal(api, that.api);
        boolean sameTenant = Objects.equal(tenantId, that.tenantId);
        boolean sameLocale = Objects.equal(locale, that.locale);
        boolean isEqualsKeys = keys.size() == that.keys.size() && keys.containsAll(that.keys);
        return apiMethod && sameTenant && sameLocale && isEqualsKeys;
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(api, tenantId, locale, keys);
    }


    /**
     * 加载数据
     *
     * @return 查询指定接口后得到的值
     */
    public Map<Serializable, Object> loadMap() {
        return loadService.findByIds(keys);
    }
}
