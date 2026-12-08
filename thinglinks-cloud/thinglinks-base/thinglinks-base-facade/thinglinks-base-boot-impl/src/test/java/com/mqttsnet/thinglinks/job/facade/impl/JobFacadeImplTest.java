package com.mqttsnet.thinglinks.job.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.job.dto.JobInfoDetailDTO;
import com.mqttsnet.thinglinks.job.dto.JobReturnT;
import com.mqttsnet.thinglinks.job.dto.XxlJobInfoVO;
import com.mqttsnet.thinglinks.job.dto.XxlJobTriggerStatusEnum;
import com.mqttsnet.thinglinks.job.facade.JobFacade;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class JobFacadeImplTest {

    private final AtomicReference<String> requestMethod = new AtomicReference<>();
    private final AtomicReference<String> requestTarget = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> accessToken = new AtomicReference<>();
    private final List<String> visitedPaths = Collections.synchronizedList(new ArrayList<>());

    private HttpServer server;
    private JobFacadeImpl facade;

    @BeforeEach
    void setUp() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.createContext("/thinglinks-job-admin/api/jobinfo/save",
                exchange -> respond(exchange, "{\"code\":200,\"data\":\"42\"}"));
        this.server.createContext("/thinglinks-job-admin/api/jobinfo/start",
                exchange -> respond(exchange, "{\"code\":200}"));
        this.server.createContext("/thinglinks-job-admin/api/jobinfo/loadById",
                exchange -> respond(exchange, "{\"code\":200,\"data\":{\"id\":42}}"));
        this.server.createContext("/thinglinks-job-admin/api/jobinfo/remove",
                exchange -> respond(exchange, "{\"code\":500,\"msg\":\"job not found\"}"));
        this.server.start();

        this.facade = new JobFacadeImpl();
        ReflectionTestUtils.setField(this.facade, "jobServerUrl",
                "http://127.0.0.1:" + this.server.getAddress().getPort());
        ReflectionTestUtils.setField(this.facade, "accessToken", "test-token");
    }

    @AfterEach
    void tearDown() {
        this.server.stop(0);
    }

    @Test
    void saveUsesPostAndReturnsActualJobId() {
        XxlJobInfoVO request = new XxlJobInfoVO();
        request.setJobGroupName("thinglinks-base-server");
        request.setGlueUpdatetime(new Date(0));

        R<String> result = this.facade.addTimingTask(request);

        assertThat(result.getIsSuccess()).isTrue();
        assertThat(result.getData()).isEqualTo("42");
        assertThat(this.requestMethod).hasValue("POST");
        assertThat(this.requestBody.get()).contains("\"jobGroupName\":\"thinglinks-base-server\"");
        assertThat(this.requestBody.get()).contains("\"glueUpdatetime\"");
        assertThat(this.requestBody.get()).doesNotContain("\"glueupdatedTime\"");
        assertThat(this.accessToken).hasValue("test-token");
        // 未要求运行态，不该访问 /start
        assertThat(this.visitedPaths).doesNotContain("/thinglinks-job-admin/api/jobinfo/start");
    }

    @Test
    void saveThenStartWhenCallerWantsTheJobRunning() {
        // 调度中心的建任务协议是两段式：/save 建出来是停止态，运行态要靠 /start 补
        XxlJobInfoVO request = new XxlJobInfoVO();
        request.setJobGroupName("thinglinks-base-server");
        request.setTriggerStatus(XxlJobTriggerStatusEnum.RUNNING.getValue());

        R<String> result = this.facade.addTimingTask(request);

        assertThat(result.getIsSuccess()).isTrue();
        assertThat(result.getData()).isEqualTo("42");
        assertThat(this.visitedPaths).containsExactly(
                "/thinglinks-job-admin/api/jobinfo/save",
                "/thinglinks-job-admin/api/jobinfo/start");
        assertThat(this.requestBody.get()).contains("id=42");
    }

    @Test
    void loadUsesGetQueryParameterAndDeserializesJob() {
        JobReturnT<JobInfoDetailDTO> result = this.facade.loadById(42);

        assertThat(result.getCode()).isEqualTo(200);
        assertThat(result.getContent().getId()).isEqualTo(42);
        assertThat(this.requestMethod).hasValue("GET");
        assertThat(this.requestTarget.get()).endsWith("?id=42");
    }

    @Test
    void mutationPreservesXxlJobErrorResponse() {
        JobReturnT<String> result = this.facade.removeJob(99);

        assertThat(result.getCode()).isEqualTo(500);
        assertThat(result.getMsg()).isEqualTo("job not found");
        assertThat(result.getContent()).isNull();
        assertThat(this.requestMethod).hasValue("POST");
        assertThat(this.requestBody.get()).contains("id=99");
    }

    @Test
    void resolvesLegacyStandaloneJobPropertiesDuringRollingUpgrade() {
        new ApplicationContextRunner()
                .withPropertyValues(
                        "thinglinks.feign.job.job-server=http://legacy-job:18767",
                        "thinglinks.feign.job.accessToken=legacy-token")
                .withBean(JobFacadeImpl.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    JobFacadeImpl bean = context.getBean(JobFacadeImpl.class);
                    assertThat(ReflectionTestUtils.getField(bean, "jobServerUrl"))
                            .isEqualTo("http://legacy-job:18767");
                    assertThat(ReflectionTestUtils.getField(bean, "accessToken"))
                            .isEqualTo("legacy-token");
                });
    }

    private void respond(HttpExchange exchange, String responseJson) throws IOException {
        this.visitedPaths.add(exchange.getRequestURI().getPath());
        this.requestMethod.set(exchange.getRequestMethod());
        this.requestTarget.set(exchange.getRequestURI().toString());
        this.requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        this.accessToken.set(exchange.getRequestHeaders().getFirst(JobFacade.HEADER_NAME));
        byte[] response = responseJson.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
}
