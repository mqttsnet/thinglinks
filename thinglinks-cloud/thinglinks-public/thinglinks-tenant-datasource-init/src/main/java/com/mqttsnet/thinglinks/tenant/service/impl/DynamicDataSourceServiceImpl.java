package com.mqttsnet.thinglinks.tenant.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.druid.util.JdbcUtils;
import com.baomidou.dynamic.datasource.DynamicRoutingDataSource;
import com.baomidou.dynamic.datasource.creator.DataSourceProperty;
import com.baomidou.dynamic.datasource.creator.DatasourceInitProperties;
import com.baomidou.dynamic.datasource.creator.DefaultDataSourceCreator;
import com.baomidou.dynamic.datasource.creator.druid.DruidConfig;
import com.baomidou.dynamic.datasource.ds.ItemDataSource;
import com.baomidou.dynamic.datasource.exception.ErrorCreateDataSourceException;
import com.baomidou.dynamic.datasource.spring.boot.autoconfigure.DynamicDataSourceProperties;
import com.baomidou.dynamic.datasource.toolkit.DynamicDataSourceContextHolder;
import com.baomidou.mybatisplus.annotation.DbType;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.properties.DatabaseProperties;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.DbPlusUtil;
import com.mqttsnet.thinglinks.model.enumeration.system.DefTenantStatusEnum;
import com.mqttsnet.thinglinks.model.enumeration.system.TenantConnectTypeEnum;
import com.mqttsnet.thinglinks.tenant.dynamic.processor.DsThreadProcessor;
import com.mqttsnet.thinglinks.tenant.mapper.InitDatabaseMapper;
import com.mqttsnet.thinglinks.tenant.model.DefDatasourceConfigBO;
import com.mqttsnet.thinglinks.tenant.model.DefTenantBO;
import com.mqttsnet.thinglinks.tenant.service.DataSourceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;


/**
 * 数据源管理
 * <p>
 * thinglinks.database.multiTenantType=DATASOURCE 时，该类才会生效
 *
 * @author mqttsnet
 * @date 2020年03月15日11:35:08
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Primary
public class DynamicDataSourceServiceImpl implements DataSourceService {

    private static final String SCHEMA_PATH = "schema/{}/{}.sql";
    private static final String DATA_PATH = "data/{}/{}.sql";
    private final DataSource dataSource;
    private final DefaultDataSourceCreator defaultDataSourceCreator;
    private final DatabaseProperties databaseProperties;
    private final DynamicDataSourceProperties properties;
    private final InitDatabaseMapper initDbMapper;

    @Override
    public Set<String> findAll() {
        DynamicRoutingDataSource ds = (DynamicRoutingDataSource) dataSource;
        return ds.getDataSources().keySet();
    }

    @Override
    public boolean check(Long tenantId) {
        List<String> initDatabasePrefix = databaseProperties.getInitDatabasePrefix();
        ArgumentAssert.notEmpty(initDatabasePrefix, "请先配置thinglinks.database.initDatabasePrefix");
        DynamicRoutingDataSource ds = (DynamicRoutingDataSource) dataSource;
        Map<String, DataSource> dataSourceMap = ds.getDataSources();
        return initDatabasePrefix.stream().allMatch(prefix ->
                dataSourceMap.containsKey(DsThreadProcessor.getPoolName(prefix, String.valueOf(tenantId)))
        );
    }

    @Override
    public boolean removeDbAndDs(Long tenantId) {
        DynamicRoutingDataSource ds = (DynamicRoutingDataSource) dataSource;
        databaseProperties.getInitDatabasePrefix().forEach(prefix -> {
            String database = DsThreadProcessor.getPoolName(prefix, String.valueOf(tenantId));
            if (Objects.equals(ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER, prefix)) {
                DynamicDataSourceContextHolder.push(ContextConstants.DEF_TENANT_ID_SEQ);
            }
            if (StrUtil.isNotEmpty(database)) {
                initDbMapper.dropDatabase(database);
            }
            ds.removeDataSource(database);
            DynamicDataSourceContextHolder.clear();
        });
        return true;
    }

    /**
     * 测试链接
     *
     * @param dataSourceProperty
     * @return
     */
    @Override
    public boolean testConnection(DataSourceProperty dataSourceProperty) {
        dataSourceProperty.setSeata(false);
        dataSourceProperty.setDruid(BeanUtil.toBean(properties.getDruid(), DruidConfig.class));
        // 配置获取链接等待超时的时间
        dataSourceProperty.getDruid().setMaxWait(3000);
        // 配置初始化大小、最小、最大
        dataSourceProperty.getDruid().setInitialSize(1);
        dataSourceProperty.getDruid().setMinIdle(1);
        dataSourceProperty.getDruid().setMaxActive(1);
        // 链接错误重试次数
        dataSourceProperty.getDruid().setConnectionErrorRetryAttempts(0);
        // 获取失败后中断
        dataSourceProperty.getDruid().setBreakAfterAcquireFailure(true);

        DataSource testDataSource = null;
        Connection connection = null;
        boolean flag;
        try {
            testDataSource = defaultDataSourceCreator.createDataSource(dataSourceProperty);
            connection = testDataSource.getConnection();

            int timeOut = 5;
            if (connection == null || connection.isClosed() || !connection.isValid(timeOut)) {
                log.info("链接已关闭或无效，请重试获取链接！");
                connection = testDataSource.getConnection();
            }
            flag = connection != null;
        } catch (ErrorCreateDataSourceException e) {
            log.error("数据源初始化期间出现异常", e);
            throw new BizException("数据源初始化期间出现异常", e);
        } catch (Exception e) {
            log.error("创建测试链接错误 {}", dataSourceProperty.getUrl());
            throw new BizException("创建测试链接错误 " + dataSourceProperty.getUrl(), e);
        } finally {
            if (testDataSource instanceof ItemDataSource ids) {
                ids.close();
            }
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    log.warn("关闭测试数据源链接异常", e);
                }
            }
        }
        return flag;
    }


    /**
     * 初始化数据库
     *
     * @param tenantId 明文租户编码
     */
    @Override
    public void createDatabase(Long tenantId) {
        if (CollUtil.isEmpty(databaseProperties.getInitDatabasePrefix())) {
            throw BizException.wrap("请先配置需要动态创建的数据库 库名前缀");
        }
        for (String database : databaseProperties.getInitDatabasePrefix()) {
            String databaseName = DsThreadProcessor.getPoolName(database, String.valueOf(tenantId));
            if (Objects.equals(ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER, database)) {
                createDynamicDatabaseForExtend(databaseName);
            } else {
                this.initDbMapper.createDatabase(databaseName);
                initDbMapper.grant(databaseName);
            }
        }
    }

    /**
     * 建租户的扩展库（时序库）。
     *
     * <p>建库子句按引擎取：TDengine 的 {@code vgroups/buffer/precision} 发给 ClickHouse 或
     * IoTDB 是语法错，所以不能共用一份配置。引擎由扩展库数据源 {@code "1"} 的 URL 判定，
     * 与 TDS 侧的引擎判定同源，切引擎时两边一起变。
     *
     * <p>这条路径刻意绕开 MyBatis 走原生 JDBC：MyBatis 的 {@code databaseId} 在
     * SqlSessionFactory 构建期只解析一次、取的是 primary（基础库）数据源，对扩展库无效，
     * 没法用它做方言分叉。
     *
     * @param databaseName 租户扩展库名
     */
    private void createDynamicDatabaseForExtend(String databaseName) {
        DynamicDataSourceContextHolder.push(ContextConstants.DEF_TENANT_ID_SEQ);
        try {
            String createDatabaseSql = ("create database if not exists " + databaseName
                    + " " + extendCreateDatabaseOptions()).trim();

            // Execute SQL statement
            log.info("创建数据库 SQL: {}", createDatabaseSql);
            JdbcUtils.execute(dataSource, createDatabaseSql);
            log.info("数据库 {} 创建成功", databaseName);
        } catch (Exception e) {
            log.error("扩展数据库 {} 失败: {}", databaseName, e.getMessage(), e);
            throw BizException.wrap("创建数据库失败: " + databaseName, e);
        } finally {
            DynamicDataSourceContextHolder.clear();
        }
    }

    /**
     * 按扩展库引擎取建库选项。识别不出引擎时回落 TDengine，与平台默认引擎一致。
     *
     * @return 建库选项子句；无需额外子句时返回空串
     */
    private String extendCreateDatabaseOptions() {
        DatabaseProperties.ExtendSqlParameters params = databaseProperties.getExtendSqlParameters();
        if (params == null) {
            return "";
        }
        String extendUrl = Optional.ofNullable(properties.getDatasource())
                .map(map -> map.get(ContextConstants.DEF_TENANT_ID_SEQ))
                .map(DataSourceProperty::getUrl)
                .orElse("");
        DbType dbType = StrUtil.isBlank(extendUrl) ? DbType.TDENGINE : DbPlusUtil.getDbType(extendUrl);
        String options = switch (dbType) {
            case CLICK_HOUSE -> params.getClickhouseCreateDatabaseOptions();
            case OTHER -> extendUrl.toLowerCase().contains(":iotdb:")
                    ? params.getIotdbCreateDatabaseOptions()
                    : params.getTdengineCreateDatabaseOptions();
            default -> params.getTdengineCreateDatabaseOptions();
        };
        return StrUtil.nullToEmpty(options);
    }

    @Override
    public boolean loadSystemDataSource() {
        List<String> status = List.of(DefTenantStatusEnum.NORMAL.getCode(), DefTenantStatusEnum.WAIT_INIT_DATASOURCE.getCode());
        List<Long> list = initDbMapper.selectTenantCodeList(status, TenantConnectTypeEnum.SYSTEM.name());
        list.forEach(tenantId -> addSystem(tenantId, false, false));
        return true;
    }

    @Override
    public boolean loadCustomDataSource() {
        List<String> status = List.of(DefTenantStatusEnum.NORMAL.getCode(), DefTenantStatusEnum.WAIT_INIT_DATASOURCE.getCode());
        List<DefDatasourceConfigBO> dcList = initDbMapper.selectDataSourceConfig(status, TenantConnectTypeEnum.CUSTOM.name());
        return addCustom(dcList, false, false);
    }

    @Override
    public boolean initDataSource(Long tenantId) {
        DefTenantBO tenant = initDbMapper.getTenantById(tenantId);
        ArgumentAssert.notNull(tenant, "您要初始化的租户不存在");
        if (TenantConnectTypeEnum.CUSTOM.eq(tenant.getConnectType())) {
            List<DefDatasourceConfigBO> dcList = initDbMapper.selectDataSourceConfigByTenantId(tenant.getId());
            return addCustom(dcList, false, true);
        } else {
            return addSystem(tenantId, false, true);
        }
    }

    @Override
    public boolean addSystemDsAndData(Long tenantId) {
        return addSystem(tenantId, true, true);
    }

    @Override
    public boolean addCustomDsAndData(Long tenantId) {
        List<DefDatasourceConfigBO> dcList = initDbMapper.selectDataSourceConfigByTenantId(tenantId);
        return addCustom(dcList, true, true);
    }

    private DbType getDbType(String url) {
        DbType dbType = DbPlusUtil.getDbType(url);
        return dbType;
    }

    private boolean addCustom(List<DefDatasourceConfigBO> dcList, boolean isInitSchema, boolean isNotErrorRetry) {
        if (CollUtil.isEmpty(dcList)) {
            return false;
        }
        DataSourceProperty defDataSourceProperty = properties.getDatasource().get(ContextConstants.DEF_TENANT_ID_STR);
        ArgumentAssert.notNull(defDataSourceProperty, "请先配置默认[{}]数据源", ContextConstants.DEF_TENANT_ID_STR);
        // REMOTE 类型的数据源初始化
        dcList.forEach(dc -> {
            DataSourceProperty dataSourceProperty = new DataSourceProperty();
            BeanUtils.copyProperties(defDataSourceProperty, dataSourceProperty);
            BeanUtils.copyProperties(dc, dataSourceProperty);
            dataSourceProperty.setPoolName(DsThreadProcessor.getPoolName(dc.getDbPrefix(), String.valueOf(dc.getTenantId())));
            if (isInitSchema) {
                applyInitScripts(dataSourceProperty, dc.getDbPrefix());
            }
            dataSourceProperty.setSeata(databaseProperties.getIsSeata());
            applyDruidConfig(dataSourceProperty);
            if (isNotErrorRetry) {
                // 链接错误重试次数
                dataSourceProperty.getDruid().setConnectionErrorRetryAttempts(0);
                // 获取失败后中断
                dataSourceProperty.getDruid().setBreakAfterAcquireFailure(true);
            }
            putDs(dataSourceProperty);
        });
        return true;
    }

    private boolean addSystem(Long tenantId, boolean isInitSchema, boolean isNotErrorRetry) {
        // 默认基础数据数据库
        DataSourceProperty defFoundationDataSourceProperty = properties.getDatasource().get(ContextConstants.DEF_TENANT_ID_STR);
        ArgumentAssert.notNull(defFoundationDataSourceProperty, "请先配置默认基础[{}]数据源", ContextConstants.DEF_TENANT_ID_STR);

        // 时序数据源只有真要建扩展库的服务才要求配置：不查扩展库的服务把 initDatabasePrefix
        // 裁成只剩基础库前缀,即可不为每个租户注册扩展库连接池
        boolean needExtend = databaseProperties.getInitDatabasePrefix()
                .contains(ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER);
        DataSourceProperty defSequentialDataSourceProperty = needExtend
                ? properties.getDatasource().get(ContextConstants.DEF_TENANT_ID_SEQ)
                : null;
        if (needExtend) {
            ArgumentAssert.notNull(defSequentialDataSourceProperty, "请先配置默认时序[{}]数据源", ContextConstants.DEF_TENANT_ID_SEQ);
        }

        // 根据前缀处理数据库
        for (String database : databaseProperties.getInitDatabasePrefix()) {
            DataSourceProperty newDataSourceProperty = new DataSourceProperty();
            BeanUtil.copyProperties(defFoundationDataSourceProperty, newDataSourceProperty);
            // 扩展数据源
            if (ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER.equals(database)) {
                BeanUtil.copyProperties(defSequentialDataSourceProperty, newDataSourceProperty);
            }
            newDataSourceProperty.setPoolName(DsThreadProcessor.getPoolName(database, String.valueOf(tenantId)));
            String url = newDataSourceProperty.getUrl();
            String tdOldDatabase = DbPlusUtil.getDataBaseNameByUrl(url);
            String tdNewDatabase = StrUtil.join(StrUtil.UNDERLINE, database, tenantId);
            newDataSourceProperty.setUrl(StrUtil.replace(url, tdOldDatabase, tdNewDatabase));
            if (isInitSchema) {
                applyInitScripts(newDataSourceProperty, database);
            }
            newDataSourceProperty.setSeata(databaseProperties.getIsSeata());
            applyDruidConfig(newDataSourceProperty);
            if (isNotErrorRetry) {
                // 链接错误重试次数
                newDataSourceProperty.getDruid().setConnectionErrorRetryAttempts(0);
                // 获取失败后中断
                newDataSourceProperty.getDruid().setBreakAfterAcquireFailure(true);
            }
            putDs(newDataSourceProperty);
        }
        return true;
    }

    /**
     * 落 Druid 连接池配置：<b>模板数据源自带的池级配置优先，没有才用全局配置</b>。
     *
     * <p>不能无条件覆盖成全局配置，否则模板池 {@code "1"} 上的池级设置传不到租户池。
     * 这对扩展库是硬伤——扩展库三选一，各引擎对连接池的要求并不相同，典型如探活语句：
     * 全局 {@code SELECT 1} 在 MySQL / TDengine / ClickHouse 上都成立，但 IoTDB 表模型会报
     * {@code From clause must not be empty}（IoTDB 2.0.8），探活失败会让整个租户扩展库池
     * 拿不出可用连接。池级配置必须能覆盖全局。
     *
     * <p>未配池级 druid 的数据源走全局配置。
     *
     * @param dataSourceProperty 待补全配置的数据源属性
     */
    /**
     * 按数据库类型挂上建表与初始化数据脚本，路径形如 {@code schema/{dbType}/{库前缀}.sql}。
     *
     * <p><b>按需挂载：脚本文件不存在就不设该项</b>。基础库靠脚本建表，必须有；扩展库(时序库)的
     * 超表与子表由产品版本发布、设备上报时自动创建，不需要脚本。而脚本路径按
     * {@code DbType.getDb()} 拼，IoTDB 在 MyBatis-Plus 的 DbType 里没有对应项、会落到
     * {@code other}，为每个引擎摆一个 {@code select 1} 占位文件既无意义又容易误导。
     * 将来某个引擎确实需要初始化脚本时，放进对应目录即可自动生效，不用改这里。
     */
    private void applyInitScripts(DataSourceProperty dataSourceProperty, String databasePrefix) {
        String dbType = getDbType(dataSourceProperty.getUrl()).getDb();
        String schema = StrUtil.format(SCHEMA_PATH, dbType, databasePrefix);
        String data = StrUtil.format(DATA_PATH, dbType, databasePrefix);
        boolean hasSchema = new ClassPathResource(schema).exists();
        boolean hasData = new ClassPathResource(data).exists();
        if (!hasSchema && !hasData) {
            log.info("数据源 {} 无初始化脚本({}), 跳过", dataSourceProperty.getPoolName(), dbType);
            return;
        }
        DatasourceInitProperties init = dataSourceProperty.getInit();
        if (init == null) {
            init = new DatasourceInitProperties();
        }
        if (hasSchema) {
            init.setSchema(schema);
        }
        if (hasData) {
            init.setData(data);
        }
        dataSourceProperty.setInit(init);
    }

    private void applyDruidConfig(DataSourceProperty dataSourceProperty) {
        if (dataSourceProperty.getDruid() == null) {
            dataSourceProperty.setDruid(properties.getDruid());
        }
    }

    private Set<String> putDs(DataSourceProperty dsp) {
        try {
            DynamicRoutingDataSource ds = (DynamicRoutingDataSource) this.dataSource;
            DataSource newDataSource = defaultDataSourceCreator.createDataSource(dsp);
            ds.addDataSource(dsp.getPoolName(), newDataSource);
            setTenantDataBaseName(dsp.getPoolName(), dsp.getUrl());
            return ds.getDataSources().keySet();
        } catch (ErrorCreateDataSourceException e) {
            log.error("数据源初始化期间出现异常", e);
            throw new BizException("数据源初始化期间出现异常", e);
        }
    }

    /**
     * 解析数据源 JDBC URL 中的数据库名称并登记到上下文,供多租户路由与 TDS 操作取用。
     * <p>直接解析配置 URL 取库名,不向连接池借取连接。
     *
     * @param poolName 连接池名称
     * @param jdbcUrl  数据源 JDBC URL
     */
    private void setTenantDataBaseName(String poolName, String jdbcUrl) {
        try {
            ContextUtil.setDataBase(poolName, DbPlusUtil.getDataBaseNameByUrl(jdbcUrl));
        } catch (Exception e) {
            log.error("解析数据库名称异常, poolName: {}, 原因: {}", poolName, e.getMessage());
        }
    }

}
