package com.mqttsnet.thinglinks.groovy.controller.script;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.groovy.helper.RegisterScriptHelper;
import com.mqttsnet.thinglinks.bridge.event.listener.BridgeRuleChangedEventListener;
import com.mqttsnet.thinglinks.bridge.event.publisher.BridgeEventPublisher;
import com.mqttsnet.thinglinks.entity.script.RuleGroovyScript;
import com.mqttsnet.thinglinks.manager.script.RuleGroovyScriptManager;
import com.mqttsnet.thinglinks.mapper.script.RuleGroovyScriptMapper;
import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import com.mqttsnet.thinglinks.service.script.RuleGroovyScriptService;
import com.mqttsnet.thinglinks.service.script.impl.RuleGroovyScriptServiceImpl;
import com.mqttsnet.thinglinks.vo.save.script.RuleGroovyScriptSaveVO;
import com.mqttsnet.thinglinks.vo.update.script.RuleGroovyScriptUpdateVO;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuleGroovyScriptLifecycleTest {
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Transactions {}

    @Test
    void scriptIdentityLockUsesTheConfiguredDatabaseDialect() {
        for (String db : List.of("mysql", "dm", "oracle", "sqlserver")) {
            var config = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            config.setDatabaseId(db);
            config.addMapper(RuleGroovyScriptMapper.class);
            var bound = config.getMappedStatement(RuleGroovyScriptMapper.class.getName() + ".lockIdentity")
                    .getBoundSql(null);
            assertTrue(bound.getSql().contains(db.equals("sqlserver") ? "UPDLOCK" : "FOR UPDATE"));
            assertEquals("id", bound.getParameterMappings().getFirst().getProperty());
        }
    }

    @Test
    void standardAndCustomWritesShareTheLifecycleAndKeepTheirResponseContracts() {
        var service = mock(RuleGroovyScriptService.class);
        var controller = new RuleGroovyScriptController(mock(OperationsAccess.class), null);
        ReflectionTestUtils.setField(controller, "superService", service);
        var stored = RuleGroovyScript.builder().name("示例").scriptContent("return 1").build();
        stored.setId(91L);
        var create = RuleGroovyScriptSaveVO.builder().name("示例").build();
        var edit = RuleGroovyScriptUpdateVO.builder().id(91L).enable(false).build();
        when(service.saveGroovyScript(create)).thenReturn(stored);
        when(service.updateGroovyScript(edit)).thenReturn(stored);
        when(service.getById(91L)).thenReturn(stored);
        assertSame(stored, controller.save(create).getData());
        assertSame(stored, controller.update(edit).getData());
        assertEquals("示例", controller.saveGroovyScript(create).getData().getName());
        assertSame(edit, controller.updateGroovyScript(edit).getData());
        var draft = controller.copy(91L).getData();
        assertNull(draft.getId());
        assertEquals("return 1", draft.getScriptContent());
        assertEquals(91L, stored.getId());
        verify(service, times(2)).saveGroovyScript(create);
        verify(service, times(2)).updateGroovyScript(edit);
        verify(service).getById(91L);
        verifyNoMoreInteractions(service);
    }

    @Test
    void rollbackKeepsTheWholeBatchAndCommittedDeletesInvalidateTheCache() {
        var db = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        var jdbc = new JdbcTemplate(db);
        jdbc.execute("create table scripts (id bigint primary key)");
        jdbc.update("insert into scripts values (91), (92)");
        var manager = mock(RuleGroovyScriptManager.class);
        var cache = mock(RegisterScriptHelper.class);
        var script = RuleGroovyScript.builder().scriptType("dataProtocol").channelCode("mqtt")
                .productIdentification("product").topicPattern("telemetry").build();
        script.setId(91L);
        // 模拟同批内的第二条记录被删除，前一条已执行了真实 SQL。
        when(manager.lockIdentity(91L)).thenReturn(script);
        when(manager.removeById(91L)).thenAnswer(invocation -> jdbc.update("delete from scripts where id=91") == 1);
        try (var app = new AnnotationConfigApplicationContext()) {
            ContextUtil.setTenantId(1L);
            app.register(Transactions.class, BridgeEventPublisher.class);
            app.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(db));
            app.registerBean(RuleGroovyScriptManager.class, () -> manager);
            app.registerBean(RuleGroovyScriptServiceImpl.class, () -> new RuleGroovyScriptServiceImpl(
                    null, null, app.getBean(BridgeEventPublisher.class), null));
            app.registerBean(BridgeRuleChangedEventListener.class, () -> new BridgeRuleChangedEventListener(
                    null, null, null, app.getBean(RuleGroovyScriptService.class), cache));
            app.refresh();
            var controller = new RuleGroovyScriptController(mock(OperationsAccess.class), null);
            ReflectionTestUtils.setField(controller, "superService", app.getBean(RuleGroovyScriptService.class));
            assertThrows(BizException.class, () -> controller.delete(List.of(91L, 92L)));
            assertEquals(List.of(91L, 92L), jdbc.queryForList("select id from scripts order by id", Long.class));
            verifyNoInteractions(cache);
            assertTrue(controller.delete(List.of(91L, 91L)).getData());
            assertEquals(List.of(92L), jdbc.queryForList("select id from scripts", Long.class));
            verify(cache).clear(any());
            clearInvocations(cache);

            var create = RuleGroovyScriptSaveVO.builder().scriptType("dataProtocol").channelCode("mqtt")
                    .productIdentification("product").topicPattern("new").scriptContent("return 2").enable(true).build();
            when(manager.save(any(RuleGroovyScript.class))).thenAnswer(invocation -> {
                RuleGroovyScript inserted = invocation.getArgument(0);
                inserted.setId(93L);
                return jdbc.update("insert into scripts values (93)") == 1;
            });
            var transaction = new TransactionTemplate(app.getBean(DataSourceTransactionManager.class));
            transaction.executeWithoutResult(status -> {
                assertEquals(93L, controller.save(create).getData().getId());
                verifyNoInteractions(cache);
                status.setRollbackOnly();
            });
            assertEquals(List.of(92L), jdbc.queryForList("select id from scripts", Long.class));
            verifyNoInteractions(cache);
        } finally {
            ContextUtil.remove();
            org.slf4j.MDC.clear();
            db.shutdown();
        }
    }
}
