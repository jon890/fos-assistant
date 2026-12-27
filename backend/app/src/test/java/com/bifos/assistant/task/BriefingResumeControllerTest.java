package com.bifos.assistant.task;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.application.BriefingResume;
import com.bifos.assistant.task.presentation.BriefingResumeController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 브리핑 답 [이어 하기] 경로의 응답 모양과 거절을 본다. 계약은 {@code docs/features/proactive/resume-yesterday/design.md} 의 「이어 하기 API(PR2)」 다. */
@BackendIntegrationTest
class BriefingResumeControllerTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BriefingResume resume;

    @Autowired
    ConversationPublicIdLookup publicIds;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, Instant.now().minus(Duration.ofDays(30)));
        when(currentUser.require()).thenReturn(owner);
        mvc = MockMvcBuilders.standaloneSetup(new BriefingResumeController(currentUser, resume, publicIds))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM proactive_check WHERE user_id = ?", owner.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("살아 있는 승인이면 그 대화의 공개 번호와 승인 대상을 주고 대기 줄은 주지 않는다")
    void liveShape() throws Exception {
        Long answerId = briefingWithLiveApproval();

        JsonNode view = body(send(Map.of("messageId", answerId, "itemId", "r1")), 200);

        assertThat(view.path("outcome").asString()).isEqualTo("LIVE");
        assertThat(view.path("conversationId").asString()).isEqualTo(room.publicId().toString());
        assertThat(view.path("defaultChat").asBoolean()).isTrue();
        assertThat(view.path("target").path("kind").asString()).isEqualTo("approval");
        assertThat(view.path("target").path("id").asString()).isNotBlank();
        assertThat(view.has("queue")).isFalse();
    }


    @Test
    @DisplayName("로그인하지 않으면 401, 남의 답이면 404, 항목 번호 모양이 틀리면 400 이다")
    void refuses() throws Exception {
        Long answerId = briefingWithLiveApproval();
        CurrentUser stranger = fixture.user();

        doThrow(new ApiException(ErrorCode.UNAUTHENTICATED, "sign in first")).when(currentUser).require();
        body(send(Map.of("messageId", answerId, "itemId", "r1")), 401);

        doReturn(stranger).when(currentUser).require();
        assertThat(body(send(Map.of("messageId", answerId, "itemId", "r1")), 404).path("code").asString())
            .isEqualTo("CONVERSATION_NOT_FOUND");

        doReturn(owner).when(currentUser).require();
        body(send(Map.of("messageId", answerId, "itemId", "x1")), 400);
    }


    /** 만료 전 승인 하나에서 멈춘 일을 짚은 브리핑 답이다. 답 메시지 번호다. */
    private Long briefingWithLiveApproval() {
        Instant at = Instant.now().minus(Duration.ofDays(1));
        AgentExecution turn = fixture.root(owner, agent, room, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID approval = fixture.action(turn, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        jdbc.update("UPDATE connector_action SET expires_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().plusSeconds(3600)),
            FinishedWorkFixture.bytes(approval));
        String key = "action:" + approval;
        Instant answeredAt = Instant.now().minusSeconds(600);
        AgentExecution briefing = fixture.root(owner, agent, room, answeredAt, answeredAt.plusSeconds(10), ExecutionStatus.SUCCEEDED);
        ProactiveCheck check = transactions.execute(status -> checks.save(
            ProactiveCheck.started(owner.id(), agent.id(), room.id(), CheckTrigger.BRIEFING, false, answeredAt)));
        jdbc.update("UPDATE proactive_check SET root_execution_id = ? WHERE id = ?", briefing.id(), check.id());
        transactions.executeWithoutResult(status -> checks.recordResumeItems(check.id(), ResumeItems.of(List.of(
            new ResumeItems.Item("r1", List.of(key), key, room.id(), "answer:" + turn.id(), turn.startedAt(), null, List.of())))));
        return messages.save(ChatMessage.fromAssistant(room.id(), "<result title=\"아침 브리핑\">\n<item resume=\"r1\">메일 보내기</item>\n</result>",
            briefing.id(), answeredAt.plusSeconds(10))).id();
    }


    private MockHttpServletResponse send(Map<String, Object> body) throws Exception {
        return mvc.perform(post("/api/v1/briefing/resume").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
            .andReturn()
            .getResponse();
    }


    private JsonNode body(MockHttpServletResponse response, int status) throws Exception {
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as("응답: %s", text).isEqualTo(status);
        return json.readTree(text);
    }
}
