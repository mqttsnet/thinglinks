# Nacos 配置，dataId=${applicationName}.yml，group=DEFAULT_GROUP
# 生成后请把本文件内容发布到 Nacos，本地文件仅作为模板留存。
springdoc:
  group-configs:
    - group: '${serviceName}'
      displayName: '${pg.description}'
      paths-to-match: '/**'
      packages-to-scan: ${pg.parent}

server:
  port: ${pg.serverPort?c}
