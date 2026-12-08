${projectPrefix}:
  swagger:
    version: '${r"@"}project.version${r"@"}'
  nacos:
    ip: ${r"${"}NACOS_IP:@nacos.ip@${r"}"}
    port: ${r"${"}NACOS_PORT:@nacos.port@${r"}"}
    namespace: ${r"${"}NACOS_NAMESPACE:@nacos.namespace@${r"}"}
    username: ${r"${"}NACOS_USERNAME:@nacos.username@${r"}"}
    password: ${r"${"}NACOS_PASSWORD:@nacos.password@${r"}"}
    group: DEFAULT_GROUP
    discovery:
      ip: ${r"${"}NACOS_DISCOVERY_IP:@nacos.discovery.ip@${r"}"}
  sentinel:
    dashboard: ${r"${SENTINEL_DASHBOARD:@sentinel.dashboard@}"}
  seata:
    ip: ${r"${"}SEATA_IP:@seata.ip@${r"}"}
    port: ${r"${"}SEATA_PORT:@seata.port@${r"}"}
    namespace: ${r"${"}SEATA_NAMESPACE:@seata.namespace@${r"}"}

spring:
  main:
    allow-bean-definition-overriding: true
  application:
    # 取构建期的 artifactId，与其余服务一致：写死服务名后 artifact 改名不会同步，
    # 服务会用旧名注册进 Nacos，网关 lb:// 找不到，且启动不报错
    name: '${r"@"}project.artifactId${r"@"}'
    # 此参数一定要和 thinglinks-gateway-server.yml 文件中配置的 路由前缀(predicates参数) 一致！ （可以参考 system或base 服务）
    path: /${serviceName}
  profiles:
    active: ${r"@"}profile.active${r"@"}
  config:
    import:
      - nacos:common.yml?group=${r"${"}${projectPrefix}.nacos.group${"}"}&refreshEnabled=true
      - nacos:redis.yml?group=${r"${"}${projectPrefix}.nacos.group${"}"}&refreshEnabled=true
      - nacos:database.yml?group=${r"${"}${projectPrefix}.nacos.group${"}"}&refreshEnabled=true
      - nacos:${r"${spring.application.name}"}.yml?refreshEnabled=true
  cloud:
    sentinel:
      enabled: true
      filter:
        enabled: true
      eager: true  # 取消Sentinel控制台懒加载
      transport:
        dashboard: ${r"${"}${projectPrefix}.sentinel.dashboard${r"}"}
    nacos:
      server-addr: ${r"${"}${projectPrefix}.nacos.ip${r"}"}:${r"${"}${projectPrefix}.nacos.port${r"}"}
      username: ${r"${"}${projectPrefix}.nacos.username${r"}"}
      password: ${r"${"}${projectPrefix}.nacos.password${r"}"}
      config:
        file-extension: yml
        namespace: ${r"${"}${projectPrefix}.nacos.namespace${r"}"}
        enabled: true
      discovery:
        server-addr: ${r"${"}${projectPrefix}.nacos.ip${r"}"}:${r"${"}${projectPrefix}.nacos.port${r"}"}
        namespace: ${r"${"}${projectPrefix}.nacos.namespace${r"}"}
        ip: ${r"${"}${projectPrefix}.nacos.discovery.ip${r"}"}
        metadata: # 元数据，用于权限服务实时获取各个服务的所有接口
          management.context-path: ${r"${"}server.servlet.context-path:${r"}"}${r"${"}spring.mvc.servlet.path:${r"}"}${r"${"}management.endpoints.web.base-path:${r"}"}
          gray_version: ${pg.author}

# 用于/actuator/info
info:
  name: '${r"@"}project.name${r"@"}'
  description: '${r"@"}project.description${r"@"}'
  version: '${r"@"}project.version${r"@"}'

# 端口和接口文档分组放在 Nacos 的 ${applicationName}.yml 中，
# 与其它服务保持一致，本文件只保留启动期必须的引导配置。
