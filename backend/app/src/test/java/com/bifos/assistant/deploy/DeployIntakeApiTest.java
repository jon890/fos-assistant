package com.bifos.assistant.deploy;

import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.ConnectorsResponseContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.deploy.application.dto.IntakeStatus.State;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 받지 않는 동안 실행을 여는 사람과 관리자 요청은 본문을 처리하기 전에 거절하고, 돌던 일을 끝내는 요청은 막지 않는지 본다(무중단 배포 스펙 REQ1).
 * 끊길 일이 없다고 답한 뒤 이어지는 실행은 미뤘다가 풀린 뒤 여는지도 본다(REQ4).
 *
 * <p>보안 필터 없이 MVC 만 띄운다. 검사는 요청 검사가 controller 보다 먼저 거절하는지만 본다. 막지 않는 요청은 로그인이 없어 controller 가
 * 거절하지만 그 거절이 받지 않기 때문이 아님을 본다.
 */
@BackendIntegrationTest
class DeployIntakeApiTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    DeployIntake intake;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    NextTurnDispatcher dispatcher;

    @Autowired
    PendingMessageStore pendingMessages;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        DeployIntakeTestSupport.settleLeftoverWork(jdbc);
        mvc = MockMvcBuilders.webAppContextSetup(context).alwaysExpect(ChatResponseContract.matches())
            .alwaysExpect(ConnectorsResponseContract.matches()).build();
    }


    @Test
    @DisplayName("받지 않는 동안 보내기, 대기 글, 승인과 거절, 위임 다시 시도, 살펴보기, 관리자 확인과 평가는 409 SERVICE_UPDATING 이고 아무것도 저장하지 않는다")
    void rejectsRunOpeningRequestsBeforeTheirBody() throws Exception {
        long messages = count("chat_message");
        long pending = jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE pending_messages IS NOT NULL", Long.class);
        long executions = count("agent_execution");
        intake.pause(false);
        UUID id = UUID.randomUUID();

        List<RequestBuilder> blocked = List.of(
            json(post("/api/v1/chat/messages"), "{\"text\":\"안녕\"}"),
            json(post("/api/v1/chat/messages/stream"), "{\"text\":\"안녕\"}"),
            post("/api/v1/chat/conversations/{id}/regenerate/stream", id),
            post("/api/v1/chat/conversations/{id}/deliveries/{d}/retry/stream", id, 1L),
            json(post("/api/v1/chat/conversations/{id}/pending", id), "{\"text\":\"안녕\"}"),
            post("/api/v1/chat/conversations/{id}/pending/send", id),
            post("/api/v1/connector-actions/{id}/approve", id),
            post("/api/v1/connector-actions/{id}/reject", id),
            post("/api/v1/connector-actions/{id}/acknowledge", id),
            json(post("/api/v1/chat/skill-delegations"), "{}"),
            post("/api/v1/agents/{code}/proactive-check/runs", "assistant"),
            post("/api/v1/tasks/{taskId}/runs", id),
            post("/api/v1/briefing/runs"),
            post("/api/v1/admin/quality/checks"),
            post("/api/v1/admin/quality/checks/{id}/retry", id),
            post("/api/v1/admin/quality/evals"));
        for (RequestBuilder request : blocked) {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            assertThat(response.getStatus()).as(request.toString()).isEqualTo(409);
            assertThat(response.getContentAsString()).contains("SERVICE_UPDATING");
        }

        assertThat(count("chat_message")).isEqualTo(messages);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE pending_messages IS NOT NULL", Long.class))
            .isEqualTo(pending);
        assertThat(count("agent_execution")).isEqualTo(executions);
    }


    @Test
    @DisplayName("받지 않는 동안에도 중지와 대기 글 삭제는 받지 않기로 거절하지 않는다")
    void doesNotRejectStopAndCancel() throws Exception {
        intake.pause(false);
        UUID id = UUID.randomUUID();

        for (RequestBuilder request : List.of(
            post("/api/v1/chat/executions/{id}/stop", 1L),
            delete("/api/v1/chat/conversations/{id}/pending/{p}", id, 1L))) {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            assertThat(response.getContentAsString()).as(request.toString()).doesNotContain("SERVICE_UPDATING");
            assertThat(response.getStatus()).isNotEqualTo(409);
        }
    }


    @Test
    @DisplayName("기다리는 중에는 이어지는 실행을 열고, 끊길 일이 없다고 답한 뒤에는 미뤘다가 풀리면 기동 뒤처럼 다시 깨운다")
    void defersFollowUpsAfterDrainAndWakesOnRelease() throws Exception {
        Admission running = intake.admitRequest().orElseThrow();
        Long pauseId = intake.pause(false).pauseId();
        dispatcher.tryNext(-1L);
        verify(pendingMessages).read(-1L);

        running.close();
        assertThat(intake.status(pauseId).state()).isEqualTo(State.DRAINED);
        clearInvocations(pendingMessages);
        dispatcher.tryNext(-1L);
        verify(pendingMessages, never()).read(anyLong());

        intake.release(pauseId);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        verify(pendingMessages, atLeastOnce()).conversationsReadyToSend();
    }


    private static RequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }


    private long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }
}
