package com.bifos.assistant.taskcatalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.taskcatalog.application.ResumeCards;
import com.bifos.assistant.taskcatalog.presentation.TaskCatalogController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 맡길 일 탭 "이어서 하기" 경로의 응답 모양과, 다른 사용자의 열쇠로는 아무것도 바뀌지 않는지를 본다(task-catalog 스펙 REQ8, REQ16). */
@BackendIntegrationTest
class TaskCatalogControllerTest {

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
    ResumeCards cards;

    @Autowired
    ConversationPublicIdLookup publicIds;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private CurrentUser stranger;
    private Conversation room;
    private Agent agent;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        stranger = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, Instant.now().minus(Duration.ofDays(30)));
        doReturn(owner).when(currentUser).require();
        mvc = MockMvcBuilders.standaloneSetup(new TaskCatalogController(currentUser, cards, publicIds))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id IN (?, ?)", owner.id(), stranger.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("살아 있는 승인 카드는 목록에 열쇠와 제목, 멈춘 때가 있고, 이어 하면 그 대화의 공개 번호와 승인 대상을 준다")
    void listAndLiveShape() throws Exception {
        String key = "action:" + liveApproval();

        JsonNode list = body(mvc.perform(get("/api/v1/task-catalog/resume")).andReturn().getResponse(), 200);
        assertThat(list.path("cards")).hasSize(1);
        JsonNode card = list.path("cards").get(0);
        assertThat(card.path("id").asString()).isEqualTo(key);
        assertThat(card.path("title").asString()).isEqualTo("메일 보내 줘");
        assertThat(card.path("stoppedAt").asString()).isNotBlank();

        JsonNode view = body(send("/api/v1/task-catalog/resume", Map.of("id", key)), 200);
        assertThat(view.path("outcome").asString()).isEqualTo("LIVE");
        assertThat(view.path("conversationId").asString()).isEqualTo(room.publicId().toString());
        assertThat(view.path("target").path("kind").asString()).isEqualTo("approval");

        Conversation strangerRoom = fixture.room(stranger, fixture.agent(stranger, "남의 비서"), Instant.now().minus(Duration.ofDays(3)));
        JsonNode smuggled = body(send("/api/v1/task-catalog/resume", Map.of("id", key, "conversationId", strangerRoom.publicId().toString())),
            200);
        assertThat(smuggled.path("conversationId").asString()).as("본문의 대화 번호는 받지 않는다").isEqualTo(room.publicId().toString());
    }


    @Test
    @DisplayName("남의 열쇠로 이어 하면 그만둔 일이고 숨기기와 되돌리기는 204 지만 주인의 카드는 그대로다. 열쇠 모양이 틀리면 400 이다")
    void strangerChangesNothing() throws Exception {
        String key = "action:" + liveApproval();
        doReturn(stranger).when(currentUser).require();

        assertThat(body(send("/api/v1/task-catalog/resume", Map.of("id", key)), 200).path("outcome").asString()).isEqualTo("STOPPED");
        assertThat(send("/api/v1/task-catalog/resume/hide", Map.of("id", key, "requestKey", "r")).getStatus()).isEqualTo(204);
        assertThat(send("/api/v1/task-catalog/resume/restore", Map.of("id", key)).getStatus()).isEqualTo(204);
        assertThat(send("/api/v1/task-catalog/resume", Map.of("id", "conversation:1")).getStatus()).isEqualTo(400);

        assertThat(cards.list(owner)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id IN (?, ?)", Integer.class, owner.id(),
            stranger.id())).isZero();
    }


    /** 만료 전 승인 하나에서 멈춘 일이다. 승인 줄의 공개 번호다. */
    private UUID liveApproval() {
        Instant at = Instant.now().minus(Duration.ofDays(1));
        AgentExecution turn = fixture.root(owner, agent, room, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage question = messages.save(ChatMessage.fromUser(room.id(), owner.id(), "메일 보내 줘", at));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), turn.id());
        UUID approval = fixture.action(executions.findById(turn.id()).orElseThrow(), "gmail", "send_mail", "WRITE", "PENDING", null, null);
        jdbc.update("UPDATE connector_action SET expires_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().plusSeconds(3600)),
            FinishedWorkFixture.bytes(approval));
        return approval;
    }


    private MockHttpServletResponse send(String path, Map<String, Object> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
            .andReturn()
            .getResponse();
    }


    private JsonNode body(MockHttpServletResponse response, int status) throws Exception {
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as("응답: %s", text).isEqualTo(status);
        return json.readTree(text);
    }
}
