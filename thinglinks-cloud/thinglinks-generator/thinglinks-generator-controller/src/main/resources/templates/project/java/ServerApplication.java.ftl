package ${pg.parent};

<#list applicationImport as pkg>
import ${pkg};
</#list>
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

import java.net.UnknownHostException;
<#if componentScanStaticImport?has_content>

<#list componentScanStaticImport as staticImport>
import static ${staticImport};
</#list>
</#if>

/**
 * ${pg.description}启动类
 *
 * @author ${pg.author}
 * @date ${datetime}
 */
@SpringBootApplication
<#--
  扫描范围必须覆盖公共配置所在的业务包：
  全局异常处理与 Web 配置由 thinglinks-common-config 提供，
  Mybatis 与数据源配置（含数据权限、租户列拦截器）由 thinglinks-datasource-config 提供，
  两者的配置类同在该包下靠组件扫描生效，不再由本服务生成同名配置类。
-->
@ComponentScan({<#list componentScanExpressions as expression>${expression}<#sep>, </#sep></#list>})
@EnableAspectJAutoProxy(proxyTargetClass = true, exposeProxy = true)
@EnableFormValidator
public class ${serviceNameUpper}ServerApplication extends ServerApplication {
    public static void main(String[] args) throws UnknownHostException {
        start(${serviceNameUpper}ServerApplication.class, args);
    }
}
