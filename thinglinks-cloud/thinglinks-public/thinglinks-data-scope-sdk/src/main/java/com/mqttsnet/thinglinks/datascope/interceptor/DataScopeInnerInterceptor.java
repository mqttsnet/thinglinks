package com.mqttsnet.thinglinks.datascope.interceptor;

import cn.hutool.core.collection.CollUtil;
import com.baomidou.mybatisplus.core.plugins.InterceptorIgnoreHelper;
import com.baomidou.mybatisplus.core.toolkit.CollectionUtils;
import com.baomidou.mybatisplus.core.toolkit.ExceptionUtils;
import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.datascope.entity.DefResourceDataScope;
import com.mqttsnet.thinglinks.datascope.model.DataFieldProperty;
import com.mqttsnet.thinglinks.datascope.model.DataScopeEnum;
import com.mqttsnet.thinglinks.datascope.provider.DataScopeContext;
import com.mqttsnet.thinglinks.datascope.provider.DataScopeProvider;
import com.mqttsnet.thinglinks.datascope.service.DataScopeService;
import com.mqttsnet.thinglinks.datascope.utils.ScopeUtils;
import com.mqttsnet.thinglinks.model.enumeration.base.RoleCategoryEnum;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.WithItem;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * mybatis 数据权限拦截器
 * <p>
 *
 * @author mqttsnet
 * @date 2020/9/27 10:00 上午
 */
@Slf4j
public class DataScopeInnerInterceptor implements InnerInterceptor {

    @Autowired
    @Lazy
    private DataScopeService dataScopeService;
    @Autowired
    @Lazy
    private DataScopeContext dataScopeContext;

    /**
     * 已经提醒过"页面没配数据权限"的 {@code applicationId:path}。
     * <p>只用来抑制重复日志，元素数量被页面数量封住，不会无限增长。
     */
    private final Set<String> unconfiguredPathsWarned = ConcurrentHashMap.newKeySet();

    /**
     * 1, 请求头携带当前页面地址
     * 2，根据页面地址，查询该页面的列表权限（个人，当前部门，当前公司，自定义）
     * 3. 根据类型，查询实际过滤值
     * 4. 只拼接 where 条件
     */
    @Override
    public void beforeQuery(Executor executor, MappedStatement ms, Object parameter, RowBounds rowBounds, ResultHandler resultHandler, BoundSql boundSql) {
        // 优先判断是否手动调用了 DataScopeHelper方法
        List<DataFieldProperty> dataFieldProperties = DataScopeHelper.getLocalDataScope();
        DataScopeHelper.clearDataScope();
        if (CollUtil.isEmpty(dataFieldProperties)) {
            // 解析Mapper方法上的 @DataScope 注解，并将 @DataScope 封装到 List<DataFieldProperty>
            dataFieldProperties = ScopeUtils.buildDataScopeProperty(ms.getId());
        }
        if (CollUtil.isEmpty(dataFieldProperties)) {
            return;
        }
        // 原始SQL
        String originalSql = boundSql.getSql();
        try {
            dataFieldProperties = findDataFieldProperty(dataFieldProperties);
            if (CollUtil.isEmpty(dataFieldProperties)) {
                return;
            }

            String newSql;

            Statement statement = CCJSqlParserUtil.parse(originalSql);

            // 将数据权限控制SQL动态拼接到原始SQL中
            this.processSelect((Select) statement, dataFieldProperties);

            newSql = statement.toString();

            // 拼接后的SQL替换原始SQL
            PluginUtils.MPBoundSql mpBoundSql = PluginUtils.mpBoundSql(boundSql);
            mpBoundSql.sql(newSql);
        } catch (JSQLParserException e) {
            throw ExceptionUtils.mpe("数据权限sql拼接失败, Error SQL: %s", e.getCause(), originalSql);
        } finally {
            DataScopeHelper.clearDataScope();
        }
    }

    public List<DataFieldProperty> findDataFieldProperty(List<DataFieldProperty> dataFieldProperties) {
        InterceptorIgnoreHelper.clearIgnoreStrategy();
        Long employeeId = ContextUtil.getEmployeeId();
        Long applicationId = ContextUtil.getApplicationId();
        String path = ContextUtil.getPath();
        ArgumentAssert.notEmpty(path, "请在请求头中携带访问的页面路径");
        log.info("path={}, employeeId={}, applicationId={}, tenantId={}", path, employeeId, applicationId, ContextUtil.getTenantId());
        boolean emptyTenant = ContextUtil.isEmptyTenantId();
        if (emptyTenant) {
            return Collections.emptyList();
        }
        // 1 查询员工拥有的数据权限，def_resource表的ID  （查base库）
        List<Long> resourceIdList = dataScopeService.selectDataScopeIdByEmployeeId(employeeId, RoleCategoryEnum.DATA_SCOPE.getCode());

        // 2 查询员工访问页面需要的数据权限 （查default库）
        DefResourceDataScope resourceDataScope = dataScopeService.getDataScopeByPath(applicationId, path, resourceIdList);

        // 3. 页面没配数据权限：这里返回空列表，一个 where 都不拼。
        //    调用方是显式开了数据范围才走到这一步的，它以为查询已经被过滤，实际没有——
        //    这种"装上了但没生效"完全没有外部现象，只能靠日志暴露。按页面路径各提醒一次，
        //    避免每条查询刷一行；配上之后自然就不再出现。
        if (resourceDataScope == null) {
            if (unconfiguredPathsWarned.add(applicationId + ":" + path)) {
                log.warn("页面未配置数据权限，本次查询未按数据范围过滤: applicationId={}, path={}",
                        applicationId, path);
            }
            return Collections.emptyList();
        }

        // 4. 根据数据权限的类型，封装 DataFieldProperty
        String type = resourceDataScope.getDataScope();
        if (DataScopeEnum.CUSTOM.eq(type)) {
            type = resourceDataScope.getCustomClass();
        }

        // 5. 调用数据权限实现类 （查base库）
        DataScopeProvider dataScopeProvider = dataScopeContext.getDataScopeProvider(type);
        return dataScopeProvider.findDataFieldProperty(dataFieldProperties);
    }


    protected void processSelect(Select select, List<DataFieldProperty> dataFieldPropertyList) {
        processSelectBody(select.getSelectBody(), dataFieldPropertyList);

        // with 语句
        List<WithItem<?>> withItemsList = select.getWithItemsList();
        if (!CollectionUtils.isEmpty(withItemsList)) {
            withItemsList.forEach(item -> processSelectBody(item.getSelect(), dataFieldPropertyList));
        }
    }

    protected void processSelectBody(Select selectBody, List<DataFieldProperty> dataFieldPropertyList) {
        if (selectBody == null) {
            return;
        }
        if (selectBody instanceof PlainSelect sb) {
            // select 语句
            processPlainSelect(sb, dataFieldPropertyList);
        } else if (selectBody instanceof ParenthesedSelect parenthesedSelect) {
            // with 语句
            processSelectBody(parenthesedSelect.getSelect(), dataFieldPropertyList);
        } else if (selectBody instanceof SetOperationList operationList) {
            //  UNION 并集
            //  INTERSECT 交集
            //  EXCEPT 差集  MySQL不支持直接使用EXCEPT或MINUS操作符
            //  MINUS 差集   MySQL不支持直接使用EXCEPT或MINUS操作符
            List<Select> selectBodyList = operationList.getSelects();
            if (CollectionUtils.isNotEmpty(selectBodyList)) {
                selectBodyList.forEach(body -> processSelectBody(body, dataFieldPropertyList));
            }
        }

    }


    /**
     * 处理 PlainSelect
     */
    protected void processPlainSelect(PlainSelect plainSelect, List<DataFieldProperty> dataFieldPropertyList) {
        for (DataFieldProperty dsField : dataFieldPropertyList) {
            Expression where = plainSelect.getWhere();
            plainSelect.setWhere(builderExpression(where, dsField));
        }
    }


    protected Expression builderExpression(Expression currentExpression, DataFieldProperty dsField) {
        List<Long> values = dsField.getValues();

        if (values.size() > 1) {
            LongValue[] tenantIdList = values.stream().map(LongValue::new).toArray(LongValue[]::new);
            ExpressionList<LongValue> expressionList = new ExpressionList<>(tenantIdList);

            Expression listExpression = new ParenthesedExpressionList<>().withExpressions(expressionList);
            InExpression inExpression = new InExpression();
            inExpression.setLeftExpression(new Column(dsField.getAliasDotField()));
            inExpression.setRightExpression(listExpression);

            if (currentExpression == null) {
                return inExpression;
            }
            if (currentExpression instanceof OrExpression) {
                return new AndExpression(new ParenthesedExpressionList(currentExpression), inExpression);
            } else {
                return new AndExpression(currentExpression, inExpression);
            }
        } else {
            EqualsTo equalsTo = new EqualsTo(new Column(dsField.getAliasDotField()), new LongValue(values.get(0)));

            if (currentExpression == null) {
                return equalsTo;
            }
            if (currentExpression instanceof OrExpression) {
                return new AndExpression(new ParenthesedExpressionList(currentExpression), equalsTo);
            } else {
                return new AndExpression(currentExpression, equalsTo);
            }
        }
    }


}
