package com.bifos.assistant.chat.presentation;

import com.bifos.assistant.testsupport.ChatResponseContract;
import java.time.Instant;
import com.bifos.assistant.testsupport.MidTurnTestUsersList;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.chat.nextturn.presentation.PendingMessageController;
import com.bifos.assistant.chat.turn.presentation.ChatDtos;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대기 줄 경로 넷의 응답 상태와 모양을 본다.
 *
 * <p>검사마다 그 대화의 turn 잠금을 잡아 둔다. 잡지 않으면 더한 글이 곧바로 turn 으로 나가 Hermes 를 부른다.
 * 잠금을 풀기 전에 대기 행을 비워 풀 때도 turn 이 열리지 않게 한다. 남은 행은 다른 검사 문맥의 기동 확인이 보낸다.
 */
@BackendIntegrationTest
class PendingMessageControllerTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    PendingMessageService pending;

    @Autowired
    ChatService chat;

    @Autowired
    ConversationAccess access;

    @Autowired
    ConversationEntry conversationEntry;

    @Autowired
    TurnCancellation turns;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    MidTurnTestUsersList midTurnUsers;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private MockMvc mvc;
    private CurrentUser dad;
    private Conversation conversation;
    private TurnHandle running;


    @BeforeEach
    void setUp() {
        PendingQueueFixtures.clearAll(jdbc);
        mvc = MockMvcBuilders.standaloneSetup(new PendingMessageController(pending, currentUser, access, conversationEntry))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
        dad = signedIn("pending-dad-" + UUID.randomUUID());
        conversation = chat.openRoom(dad);
        running = turns.open(dad.id(), conversation.id());
    }


    @AfterEach
    void tearDown() {
        PendingQueueFixtures.clearAll(jdbc);
        turns.close(running);
    }


    @Test
    @DisplayName("더하면 201 과 대기 줄을, 읽으면 200 을, 취소하면 204 를, 풀면 202 를 돌려준다")
    void returnsStatusAndQueueForEachPath() throws Exception {
        MockHttpServletResponse added = mvc.perform(post(path(), conversation.publicId())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"text\":\"기다릴 글\"}"))
            .andReturn()
            .getResponse();

        assertThat(added.getStatus()).isEqualTo(201);
        JsonNode queue = bodyOf(added);
        assertThat(queue.path("held").asBoolean()).isFalse();
        assertThat(queue.path("items")).hasSize(1);
        JsonNode item = queue.path("items").get(0);
        assertThat(item.path("text").asString()).isEqualTo("기다릴 글");
        assertThat(item.hasNonNull("createdAt")).as("받은 줄: %s", item).isTrue();
        long pendingId = item.path("id").asLong();
        JsonNode justAdded = queue.path("added");
        assertThat(justAdded.path("id").asLong()).as("방금 더한 글: %s", queue).isEqualTo(pendingId);
        assertThat(justAdded.path("text").asString()).isEqualTo("기다릴 글");
        assertThat(justAdded.hasNonNull("createdAt")).isTrue();

        MockHttpServletResponse read = mvc.perform(get(path(), conversation.publicId())).andReturn().getResponse();
        assertThat(read.getStatus()).isEqualTo(200);
        assertThat(bodyOf(read).path("items").get(0).path("id").asLong()).isEqualTo(pendingId);
        assertThat(bodyOf(read).has("added")).as("대기 줄 읽기에는 방금 더한 글이 없다").isFalse();

        MockHttpServletResponse sent = mvc.perform(post(path() + "/send", conversation.publicId()))
            .andReturn()
            .getResponse();
        assertThat(sent.getStatus()).isEqualTo(202);
        assertThat(bodyOf(sent).path("items")).as("도는 turn 이 있어 아직 줄에 있다").hasSize(1);
        assertThat(bodyOf(sent).has("added")).isFalse();

        MockHttpServletResponse cancelled = mvc.perform(
            delete(path() + "/{pendingId}", conversation.publicId(), pendingId))
            .andReturn()
            .getResponse();
        assertThat(cancelled.getStatus()).isEqualTo(204);
        assertThat(PendingQueueFixtures.rows(pendingRows, conversation.id()))
            .isEmpty();
    }


    @Test
    @DisplayName("steer 표시를 실어도 끼울 루트 run 이 없으면 대기 줄에 남고 글에 steering 과 messageId 칸이 있다")
    void steerRequestWithoutRootRunStaysQueued() throws Exception {
        MockHttpServletResponse added = mvc.perform(post(path(), conversation.publicId())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new ChatDtos.PendingMessageRequest("끼울 글", true))))
            .andReturn()
            .getResponse();

        assertThat(added.getStatus()).isEqualTo(201);
        JsonNode item = bodyOf(added).path("items").get(0);
        assertThat(item.path("text").asString()).isEqualTo("끼울 글");
        assertThat(item.path("steering").asBoolean()).isFalse();
        assertThat(item.has("messageId")).as("받은 줄: %s", item).isTrue();
        assertThat(item.path("messageId").isNull()).isTrue();
    }


    @Test
    @DisplayName("대기 줄이 비어 있으면 held 가 거짓이고 items 가 빈 목록이다")
    void returnsEmptyQueueWhenNothingQueued() throws Exception {
        MockHttpServletResponse read = mvc.perform(get(path(), conversation.publicId())).andReturn().getResponse();

        assertThat(read.getStatus()).isEqualTo(200);
        assertThat(bodyOf(read).path("held").asBoolean()).isFalse();
        assertThat(bodyOf(read).path("items").isArray()).isTrue();
        assertThat(bodyOf(read).path("items")).isEmpty();
    }


    @Test
    @DisplayName("빈 글은 400 VALIDATION_FAILED 다")
    void rejectsBlankText() throws Exception {
        MockHttpServletResponse response = add(conversation.publicId(), " ");

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(bodyOf(response).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(PendingQueueFixtures.rows(pendingRows, conversation.id()))
            .isEmpty();
    }


    @Test
    @DisplayName("8000자는 받고 8001자는 400 이다")
    void acceptsTextAtLimitAndRejectsOverLimit() throws Exception {
        MockHttpServletResponse over = add(conversation.publicId(), "가".repeat(8001));
        assertThat(over.getStatus()).isEqualTo(400);
        assertThat(bodyOf(over).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        MockHttpServletResponse atLimit = add(conversation.publicId(), "가".repeat(8000));
        assertThat(atLimit.getStatus()).isEqualTo(201);
    }


    @Test
    @DisplayName("남의 대화는 404 CONVERSATION_NOT_FOUND 다")
    void rejectsOthersConversation() throws Exception {
        UUID dadsConversation = conversation.publicId();
        signedIn("pending-stranger-" + UUID.randomUUID());

        MockHttpServletResponse added = add(dadsConversation, "글");
        MockHttpServletResponse read = mvc.perform(get(path(), dadsConversation)).andReturn().getResponse();

        assertThat(added.getStatus()).isEqualTo(404);
        assertThat(bodyOf(added).path("code").asString()).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(read.getStatus()).isEqualTo(404);
        assertThat(PendingQueueFixtures.rows(pendingRows, conversation.id()))
            .isEmpty();
    }


    @Test
    @DisplayName("없는 대기 메시지를 취소하면 404 PENDING_MESSAGE_NOT_FOUND 다")
    void rejectsCancellingMissingPendingMessage() throws Exception {
        MockHttpServletResponse response = mvc.perform(
            delete(path() + "/{pendingId}", conversation.publicId(), Long.MAX_VALUE))
            .andReturn()
            .getResponse();

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(bodyOf(response).path("code").asString()).isEqualTo("PENDING_MESSAGE_NOT_FOUND");
    }


    private Long seed(String text, PendingJudgment judgment) {
        PendingMessages changed = pendingRows.change(conversation.id(), queue -> {
            PendingMessages appended = queue.append(text, Instant.now());
            return judgment == null ? appended : appended.withJudgment(appended.items().getLast().id(), judgment, 1L, null);
        });
        return changed.items().getLast().id();
    }


    private MockHttpServletResponse steerNow(UUID conversationId, Long pendingId) throws Exception {
        return mvc.perform(post(path() + "/{pendingId}/steer", conversationId, pendingId)).andReturn().getResponse();
    }


    @Test
    @DisplayName("지금 반영은 남의 대화면 404, 기능이 꺼졌으면 400, 없는 글이면 404 PENDING_MESSAGE_NOT_FOUND 다")
    void steerNowRejectsOthersDisabledAndMissing() throws Exception {
        Long later = seed("나중 글", PendingJudgment.LATER);
        assertThat(bodyOf(steerNow(conversation.publicId(), later)).path("code").asString()).as("기능이 꺼진 사용자").isEqualTo("VALIDATION_FAILED");

        midTurnUsers.enable(dad.id());
        MockHttpServletResponse missing = steerNow(conversation.publicId(), Long.MAX_VALUE);
        assertThat(missing.getStatus()).isEqualTo(404);
        assertThat(bodyOf(missing).path("code").asString()).isEqualTo("PENDING_MESSAGE_NOT_FOUND");

        UUID dadsConversation = conversation.publicId();
        signedIn("pending-stranger-" + UUID.randomUUID());
        assertThat(steerNow(dadsConversation, later).getStatus()).isEqualTo(404);
    }


    @Test
    @DisplayName("지금 반영은 나중에가 아닌 글이면 400, 다른 글이 판단 중이면 409 CONVERSATION_BUSY 다")
    void steerNowRejectsNotLaterAndBusy() throws Exception {
        midTurnUsers.enable(dad.id());
        Long plain = seed("보통 글", null);
        assertThat(bodyOf(steerNow(conversation.publicId(), plain)).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        Long later = seed("나중 글", PendingJudgment.LATER);
        seed("판단 중 글", PendingJudgment.JUDGING);
        assertThat(bodyOf(steerNow(conversation.publicId(), later)).path("code").asString()).isEqualTo("CONVERSATION_BUSY");
    }


    @Test
    @DisplayName("넣을 답이 돌지 않으면 지금 반영은 바꾸지 않고 줄을 200 으로 돌려주며 그 글은 다음 차례로 간다")
    void steerNowWithoutRunningAnswerKeepsLater() throws Exception {
        midTurnUsers.enable(dad.id());
        Long later = seed("나중 글", PendingJudgment.LATER);

        MockHttpServletResponse response = steerNow(conversation.publicId(), later);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(bodyOf(response).path("items").get(0).path("judgment").asString()).isEqualTo("LATER");
        assertThat(pendingRows.read(conversation.id()).items().getFirst().judgment()).isEqualTo(PendingJudgment.LATER);
    }


    private static String path() {
        return "/api/v1/chat/conversations/{conversationId}/pending";
    }


    private MockHttpServletResponse add(UUID conversationId, String text) throws Exception {
        return mvc.perform(post(path(), conversationId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new ChatDtos.PendingMessageRequest(text))))
            .andReturn()
            .getResponse();
    }


    private JsonNode bodyOf(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }


    /** 사용자와 그 사람의 에이전트를 만들고 로그인한 것으로 둔다. */
    private CurrentUser signedIn(String name) {
        AppUser user = users.save(AppUser.of(name + "@example.com", name, 1L, UserRole.MEMBER));
        primaries.make(user, agents.save(Agent.of(
            name,
            name,
            name,
            "http://agent-runtime.test/p/" + name,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        CurrentUser current = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        when(currentUser.require()).thenReturn(current);
        return current;
    }
}
