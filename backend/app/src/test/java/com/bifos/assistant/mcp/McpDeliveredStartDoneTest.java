package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.orchestration.application.WorkResultSource;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 할 일의 「지금 하기」 로 시작한 일의 결과를 자동으로 전하는 실행이 그 할 일만 끝내는지 실제 HTTP 경계에서 본다(docs/features/proactive/attention/flow.md).
 */
@BackendIntegrationTest
class McpDeliveredStartDoneTest {

    private static final String PROFILE = "mcp-delivered-start";
    private static final String BILL = "공과금 확인 4471";
    private static final String BOOK = "도서 반납 2290";
    private static final String OTHER = "약 타기 9182";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    ResultDeliveryRecorder deliveries;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    FollowUpService followUpService;

    @Autowired
    FollowUpRepository followUps;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Long> createdUsers = new ArrayList<>();
    private AppUser dad;
    private Agent agent;
    private String token;
    private Conversation conversation;
    private UUID bill;
    private UUID book;
    private UUID other;


    @BeforeEach
    void setUp() {
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        dad = user("아빠");
        token = tokens.issue(PROFILE, "delivered-start").rawToken();
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversationOf(dad);
        bill = followUp(BILL);
        book = followUp(BOOK);
        other = followUp(OTHER);
    }


    @AfterEach
    void tearDown() {
        for (Long userId : createdUsers) {
            jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM follow_up WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM delegated_subtask WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM result_delivery WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", userId);
            jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", userId);
            jdbc.update("DELETE FROM conversation WHERE user_id = ?", userId);
        }
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }


    @Test
    @DisplayName("시작한 일의 성공한 결과를 전하는 실행은 그 할 일을 끝내고, 같은 사용자의 다른 할 일은 번호와 제목 모두로 거절한다")
    void finishesOnlyStartedFollowUp() throws Exception {
        AgentExecution started = startedBy(bill);
        String root = delivering(delegated(started, ExecutionStatus.SUCCEEDED));

        assertThat(text(done(root, other.toString()))).contains("not_directed");
        assertThat(text(done(root, OTHER))).contains("not_directed");
        assertThat(text(done(root, "follow-up:" + bill))).contains("\"status\":\"done\"");

        assertStatuses(FollowUpStatus.DONE, FollowUpStatus.OPEN, FollowUpStatus.OPEN);
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = ExecutionStatus.class, names = {"FAILED", "CANCELLED"})
    @DisplayName("실패하거나 멈춘 결과를 전하는 실행은 시작한 할 일도 끝내지 못한다")
    void refusesUnsuccessfulResult(ExecutionStatus status) throws Exception {
        String root = delivering(delegated(startedBy(bill), status));

        assertRefused(root);
    }


    @Test
    @DisplayName("한 할 일의 결과 가운데 하나라도 실패했으면 성공한 결과가 함께 왔어도 끝내지 못한다")
    void refusesPartlyFailedResults() throws Exception {
        AgentExecution started = startedBy(bill);
        String root = delivering(delegated(started, ExecutionStatus.SUCCEEDED), delegated(started, ExecutionStatus.FAILED));

        assertRefused(root);
    }


    @Test
    @DisplayName("할 일에서 시작하지 않은 질문이 맡긴 일의 결과와 결과 기록이 없는 실행은 전처럼 끝내지 못한다")
    void refusesResultsNotFromStart() throws Exception {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "공과금 확인해 줘", Instant.now()));
        assertRefused(delivering(delegated(asked(question), ExecutionStatus.SUCCEEDED)));

        startedBy(bill);
        String plain = McpCallSigner.newRoot();
        McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, plain);
        assertRefused(plain);
    }


    @Test
    @DisplayName("다른 대화나 다른 사용자의 결과가 묶음에 적혀 있어도 그 시작의 할 일을 끝내지 못한다")
    void refusesOtherConversationAndUser() throws Exception {
        Conversation here = conversation;
        conversation = conversationOf(dad);
        AgentExecution elsewhere = delegated(startedBy(bill), ExecutionStatus.SUCCEEDED);
        AppUser mom = user("엄마");
        AgentExecution moms = executions.save(run(null, ExecutionStatus.SUCCEEDED).userId(mom.id()).conversationId(here.id()).build());
        questions.link(moms.id(), startMessage(here, dad, bill).id());
        conversation = here;

        assertRefused(delivering(elsewhere));
        assertRefused(delivering(moms));
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화면 자동으로 전한 결과라도 끝내지 않고 확인 카드를 만들고, 다른 할 일에는 카드도 만들지 않는다")
    void confirmsAfterOutsideText() throws Exception {
        AgentExecution child = delegated(startedBy(bill), ExecutionStatus.SUCCEEDED);
        events.save(ExecutionEvent.builder().executionId(child.id()).sequence(1).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("web_search").occurredAt(Instant.now()).build());
        String root = delivering(child);

        assertThat(text(done(root, OTHER))).contains("not_directed");
        assertThat(text(done(root, BILL))).contains("\"status\":\"confirm\"");

        assertStatuses(FollowUpStatus.OPEN, FollowUpStatus.OPEN, FollowUpStatus.OPEN);
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND subject_type = 'FOLLOW_UP_CONFIRM' AND event_type = 'SURFACED'",
            Integer.class, dad.id())).isEqualTo(1);
    }


    @Test
    @DisplayName("합쳐진 시작이면 하나가 실패했어도 그 메시지가 시작한 할 일만 고를 수 있고, 모두 실패했으면 거절한다")
    void opensMergedStartsOnly() throws Exception {
        AgentExecution started = startedBy(bill, book);
        AgentExecution failed = delegated(started, ExecutionStatus.FAILED);
        assertRefused(delivering(failed));

        String root = delivering(delegated(started, ExecutionStatus.SUCCEEDED), failed);
        assertThat(text(done(root, OTHER))).contains("not_directed");
        assertThat(text(done(root, "follow-up:" + book))).contains("\"status\":\"done\"");

        assertStatuses(FollowUpStatus.OPEN, FollowUpStatus.DONE, FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("실패한 결과를 받은 실행이 다시 맡긴 일이 성공하면 처음 시작한 할 일을 끝낸다")
    void followsRedelegatedWork() throws Exception {
        String first = delivering(delegated(startedBy(bill), ExecutionStatus.FAILED));
        AgentExecution firstDelivery = executions.findAll().stream().filter(run -> first.equals(run.hermesSessionId())).findFirst().orElseThrow();

        String root = delivering(delegated(firstDelivery, ExecutionStatus.SUCCEEDED));

        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
    }


    @Test
    @DisplayName("시작한 일의 선택 카드에 답해 맡긴 일이면 그 할 일을 끝내고, 카드 뒤의 관계없는 질문이 맡긴 일이면 거절한다")
    void followsAnsweredAskCard() throws Exception {
        AgentExecution started = startedBy(bill);
        ChatMessage card = messages.save(ChatMessage.fromAssistant(conversation.id(),
            "골라 주세요.\n<ask>\n<question header=\"달\">어느 달을 볼까요?</question>\n<option>이번 달</option>\n<option>지난달</option>\n</ask>",
            started.id(), Instant.now()));
        ChatMessage reply = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "이번 달", Instant.now())
            .replyTo(new ReplyRef(card.id(), null, null)));
        String root = delivering(delegated(asked(reply), ExecutionStatus.SUCCEEDED));

        messages.save(ChatMessage.fromAssistant(conversation.id(), "봤어요", started.id(), Instant.now()));
        ChatMessage unrelated = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "날씨 알려 줘", Instant.now()));
        assertRefused(delivering(delegated(asked(unrelated), ExecutionStatus.SUCCEEDED)));

        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
    }


    @Test
    @DisplayName("나눠 맡긴 일은 하위 작업이 모두 끝나야 시작한 할 일을 끝내고, 건너뛴 줄이 있으면 끝내지 못한다")
    void judgesEverySubtaskOfWork() throws Exception {
        AgentExecution started = startedBy(bill);
        assertRefused(deliveringWork(work(started, SubtaskStatus.SUCCEEDED, SubtaskStatus.SKIPPED)));

        String root = deliveringWork(work(started, SubtaskStatus.SUCCEEDED, SubtaskStatus.SUCCEEDED));

        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
    }


    private void assertRefused(String root) throws Exception {
        assertThat(text(done(root, "follow-up:" + bill))).contains("not_directed");
        assertStatuses(FollowUpStatus.OPEN, FollowUpStatus.OPEN, FollowUpStatus.OPEN);
    }


    private void assertStatuses(FollowUpStatus... statuses) {
        assertThat(List.of(bill, book, other)).extracting(id -> followUps.findByPublicIdAndUserId(id, dad.id()).orElseThrow().status())
            .containsExactly(statuses);
    }


    /** 그 할 일들의 시작 글이 한 메시지로 간 루트 실행이다. */
    private AgentExecution startedBy(UUID... ids) {
        return asked(startMessage(conversation, dad, ids));
    }


    private ChatMessage startMessage(Conversation in, AppUser sender, UUID... ids) {
        List<SentParts.Part> parts = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (UUID id : ids) {
            String text = "시작 글 " + id;
            texts.add(text);
            parts.add(new SentParts.Part(parts.size() + 1L, text.length(), Instant.now(), null, ResumeRef.followUp(id)));
        }
        return messages.save(ChatMessage.fromUser(in.id(), sender.id(), String.join("\n\n", texts), Instant.now()).withSentParts(new SentParts(parts)));
    }


    private AgentExecution asked(ChatMessage question) {
        AgentExecution root = executions.save(run(null, ExecutionStatus.SUCCEEDED).build());
        questions.link(root.id(), question.id());
        return root;
    }


    private AgentExecution delegated(AgentExecution parent, ExecutionStatus status) {
        return executions.save(run(parent, status).build());
    }


    private AgentExecution.Builder run(AgentExecution parent, ExecutionStatus status) {
        return AgentExecution.builder().userId(dad.id()).agentId(agent.id()).conversationId(conversation.id())
            .parentExecutionId(parent == null ? null : parent.id()).rootExecutionId(parent == null ? null : parent.treeRootId())
            .profileName(PROFILE).hermesSessionId(McpCallSigner.newRoot()).costMode(CostMode.SUBSCRIPTION).status(status).startedAt(Instant.now());
    }


    private Long work(AgentExecution origin, SubtaskStatus... statuses) {
        Long workId = null;
        for (int seq = 0; seq < statuses.length; seq++) {
            DelegatedSubtask row = subtasks.save(DelegatedSubtask.waiting(workId, seq, "delivered-start-" + UUID.randomUUID(), dad.id(),
                conversation.id(), origin.id(), null, agent.id(), "확인", "확인한다", List.of(), UUID.randomUUID().toString(), null, Instant.now()));
            workId = workId == null ? row.id() : workId;
            jdbc.update("UPDATE delegated_subtask SET work_id = ?, status = ? WHERE id = ?", workId, statuses[seq].name(), row.id());
        }
        return workId;
    }


    private String delivering(AgentExecution... results) {
        return delivering(List.of(results).stream()
            .map(result -> new DeliveryItemRef(ResultDeliveryRecorder.DELEGATION_SOURCE, String.valueOf(result.id()))).toList());
    }


    private String deliveringWork(Long workId) {
        return delivering(List.of(new DeliveryItemRef(WorkResultSource.SOURCE, String.valueOf(workId))));
    }


    /** 그 결과들을 지금 전하는 실행의 root session 이다. */
    private String delivering(List<DeliveryItemRef> items) {
        String root = McpCallSigner.newRoot();
        AgentExecution run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        deliveries.attachExecution(deliveries.open(conversation.id(), items, null, Instant.now()), run.id());
        return root;
    }


    private UUID followUp(String title) {
        return followUpService.create(new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role()),
            new NewFollowUp(title, null, false, null)).publicId();
    }


    private Conversation conversationOf(AppUser owner) {
        return conversations.save(Conversation.startedBy(owner.id(), "할 일 대화", agent.id(), Instant.now()));
    }


    private AppUser user(String name) {
        AppUser saved = users.save(AppUser.of("delivered-start-" + UUID.randomUUID() + "@example.com", name, 1L, UserRole.MEMBER));
        createdUsers.add(saved.id());
        return saved;
    }


    private JsonNode done(String rootSession, String ref) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", "follow_up_done").set("arguments", json.createObjectNode().put("follow_up", ref));
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, rootSession)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }
}
