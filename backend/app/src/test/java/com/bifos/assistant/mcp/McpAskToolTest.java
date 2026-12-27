package com.bifos.assistant.mcp;

import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.notification.application.dto.NotificationCreated;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskReplies;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 맡은 에이전트의 질문 카드 도구 {@code ask_user} 를 실제 {@code /mcp} 경계에서 고정한다(docs/features/agent/delegated-ask/design.md 의 「질문
 * 올리기」, 「비서 쪽에 보이는 것」, 스펙 REQ1, REQ2).
 *
 * <p>하위 작업 실행은 대역 Hermes 가 붙잡아 두고, 그 실행의 session 으로 도구를 부른다. 그래서 질문은 실제 호출자 해석과 사용자 잠금을 거쳐 지금 실행에
 * 저장된다.
 */
@BackendIntegrationTest
@RecordApplicationEvents
class McpAskToolTest {
    private static final String SHARED = "ask-shared";
    private static final String TARGET_CODE = "ask-target";
    private static final String TARGET_PROFILE = "profile-of-" + TARGET_CODE;

    @LocalServerPort
    int port;

    @Autowired
    QuietHoursService quietHours;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRepository;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    DelegatedAskOpening askOpening;
    @Autowired
    DelegatedAskReplies askReplies;
    @Autowired
    DelegatedAsks asks;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    SubtaskScheduler scheduler;

    @Autowired
    TestClock clock;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final CountDownLatch release = new CountDownLatch(1);
    private AppUser user;
    private String sharedToken;
    private String targetToken;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(McpAskToolTest::completed);
        stub().beforeAwait(() -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        jdbc.update("DELETE FROM delegated_subtask");
        jdbc.update("DELETE FROM hermes_session_binding");
        McpCallSigner.clearRuns(jdbc, List.of(SHARED, TARGET_PROFILE));
        agents.findByCode(TARGET_CODE).ifPresent(agents::delete);
        tokenRepository.deleteAll();
        users.deleteAll();
        user = users.save(AppUser.of("ask-a@example.com", "가", 1L, UserRole.MEMBER));
        jdbc.update("DELETE FROM notification WHERE user_id = ?", user.id());
        sharedToken = tokens.issue(SHARED, "shared").rawToken();
        targetToken = tokens.issue(TARGET_PROFILE, "target").rawToken();
        agents.save(Agent.of(TARGET_CODE, "가계부 담당", TARGET_PROFILE, "http://agent-runtime.test/p/" + TARGET_CODE,
            CostMode.API, CredentialScope.DEDICATED, AgentVisibility.GROUP, user.id()));
    }


    @AfterEach
    void releaseHeldRuns() throws Exception {
        release.countDown();
        awaitTrue(() -> executions.findAll().stream().noneMatch(row -> row.status() == ExecutionStatus.RUNNING && row.subtaskId() != null),
            "도는 하위 작업 실행이 끝났다");
    }


    @Test
    @DisplayName("하위 작업 실행이 물으면 질문과 알림이 남고, 맡긴 답의 조회는 결과 대신 질문 대기를 받으며, 실행이 끝나면 줄이 멈춘다")
    void subtaskRunAsksAndLinePauses() throws Exception {
        Line line = runningLine();

        String opened = text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));

        assertThat(stub().received()).as("맡겨서 도는 실행의 지시가 결과 글 대신 ask_user 로 묻게 한다")
            .anySatisfy(command -> assertThat(command.instructions()).contains("ask_user 로 묻고"));
        assertThat(opened).contains("질문을 올렸다");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'DELEGATED_QUESTION'", Long.class,
            user.id())).isEqualTo(1L);
        JsonNode status = result(call("agent_status", json.createObjectNode().put("execution_id", line.executionId()), sharedToken,
            line.root(), line.root()));
        assertThat(status.path("ask").asString()).isEqualTo("질문 대기");
        assertThat(status.path("note").asString()).contains("일 카드에서 고르거나 이 대화에 답하기", "답을 받으면 맡긴 그 일을 이어서 한다는 것", "선택지는 되풀이하지 않는다");
        assertThat(status.path("questions").asString()).as("맡은 에이전트가 쓴 묻는 까닭").contains("<external-data>", "결제 카드 (묻는 까닭: 결제 카드가 둘이에요.");
        assertThat(status.has("output")).as("물은 실행의 정리 글은 결과가 아니다").isFalse();
        JsonNode works = result(call("agent_status", json.createObjectNode(), sharedToken, line.root(), line.root()));
        JsonNode listed = works.path("works").get(0).path("subtasks").get(0);
        assertThat(listed.path("ask").asString()).isEqualTo("질문 대기");
        assertThat(listed.path("questions").asString()).contains("<external-data>", "결제 카드 (묻는 까닭: 결제 카드가 둘이에요.");
        List<WaitingAsk> waiting = asks.waiting(user.id(), line.conversationId());
        assertThat(waiting).singleElement().satisfies(ask -> {
            assertThat(ask.agentName()).isEqualTo("가계부 담당");
            assertThat(ask.questions()).extracting(WaitingAsk.Question::text).containsExactly("어느 카드 결제만 넣을까요?");
        });
        assertThat(asks.waiting(user.id() + 1000, line.conversationId())).as("다른 사용자의 줄은 빠진다").isEmpty();

        release.countDown();

        awaitTrue(() -> subtasks.findById(line.subtaskId()).orElseThrow().status() == SubtaskStatus.PAUSED, "줄이 멈춘다");
    }


    @Test
    @DisplayName("왜 묻는지, 권장, 권장 이유가 빠지면 고칠 칸과 권장은 결정이 아니라는 안내를 적어 거절하고 아무것도 저장하지 않으며 모르는 키는 인자 오류다")
    void invalidCardIsRefusedWithFields() throws Exception {
        Line line = runningLine();
        ObjectNode question = json.createObjectNode().put("header", "결제 카드").put("text", "어느 카드 결제만 넣을까요?");
        question.set("options", json.createArrayNode()
            .add(json.createObjectNode().put("label", "국민카드"))
            .add(json.createObjectNode().put("label", "현대카드")));
        ObjectNode arguments = json.createObjectNode();
        arguments.set("questions", json.createArrayNode().add(question));

        JsonNode refused = refusal(call("ask_user", arguments, targetToken, line.session(), line.session()));
        ObjectNode unknown = cardArguments().put("extra", 1);
        HttpResponse<String> unknownKey = call("ask_user", unknown, targetToken, line.session(), line.session());

        assertThat(refused.path("code").asString()).isEqualTo("INVALID_ASK");
        assertThat(refused.path("message").asString()).contains("questions[0].why", "questions[0].options[].recommended", "questions[0].reason");
        assertThat(refused.path("next").asString()).as("권장 칸을 비워 거절받은 에이전트가 권장을 결정으로 읽고 포기하지 않게 한다")
            .contains("적힌 칸을 고쳐 ask_user 를 다시 부른다", "권장은 사람이 고르기 전에 미리 골라 보이는 제안일 뿐 결정이 아니므로");
        assertThat(McpInvalidParams.is(json.readTree(unknownKey.body()))).isTrue();
        assertThat(askedAt(line.executionId())).isNull();
    }


    @Test
    @DisplayName("맡긴 실행이 돌면, 이미 물었으면, 대화 turn 루트와 내장 하위 에이전트가 부르면 저장하지 않고 거절한다")
    void ineligibleCallersAreRefused() throws Exception {
        Line line = runningLine();
        String childSession = McpCallSigner.newRoot();
        AgentExecution child = McpCallSigner.running(executions, user.id(), line.conversationId(), TARGET_PROFILE, childSession);
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ?, delegation_key = ? WHERE id = ?", line.executionId(),
            "ask-child-" + UUID.randomUUID(), child.id());
        String nativeChild = "child-" + UUID.randomUUID();
        jdbc.update("INSERT INTO hermes_session_binding (profile_name, session_id, user_id, origin_execution_id, root_session_id,"
            + " parent_session_id, created_at, wake_eligible) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", TARGET_PROFILE, nativeChild, user.id(),
            line.executionId(), line.session(), line.session(), Timestamp.from(Instant.now()), false);
        JsonNode childRunning = refusal(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));
        JsonNode byTurn = refusal(call("ask_user", cardArguments(), sharedToken, line.root(), line.root()));
        JsonNode byNative = refusal(call("ask_user", cardArguments(), targetToken, line.session(), nativeChild));
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", child.id());

        assertThat(childRunning.path("code").asString()).isEqualTo("CHILDREN_RUNNING");
        assertThat(byTurn.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(byTurn.path("next").asString()).contains("<ask>");
        assertThat(byNative.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(askedAt(line.executionId())).isNull();

        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));
        JsonNode again = refusal(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));

        assertThat(again.path("code").asString()).isEqualTo("ALREADY_ASKED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'DELEGATED_QUESTION'", Long.class,
            user.id())).isEqualTo(1L);
    }


    @Test
    @DisplayName("그만둔 줄의 실행이 부르면 STOPPING 으로 거절하고 질문을 남기지 않는다")
    void stoppedLineRefuses() throws Exception {
        Line line = runningLine();
        jdbc.update("UPDATE delegated_subtask SET status = 'STOPPED' WHERE id = ?", line.subtaskId());

        JsonNode refused = refusal(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));

        assertThat(refused.path("code").asString()).isEqualTo("STOPPING");
        assertThat(askedAt(line.executionId())).isNull();
    }


    @Test
    @DisplayName("사용자가 대화에 쓴 답을 agent_ask_answer 로 넘기면 카드 답과 같이 저장되고 같은 session 으로 이어지며, 두 번째 답은 이미 답했다고 거절한다")
    void chatAnswerResumesAskedWork() throws Exception {
        Line line = runningLine();
        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));
        String root = laterTurn(line);

        String answered = text(call("agent_ask_answer", replyArguments(line, "현대카드"), sharedToken, root, root));
        JsonNode again = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, root, root));

        assertThat(answered).contains("답을 넘겼다");
        assertThat(again.path("code").asString()).isEqualTo("ASK_ALREADY_ANSWERED");
        assertThat(asks.waiting(user.id(), line.conversationId())).isEmpty();
        release.countDown();
        awaitTrue(() -> stub().received().stream().anyMatch(run -> run.sessionId().equals(line.session()) && run.input().contains("결제 카드: 현대카드")),
            "답을 받은 하위 작업이 같은 session 으로 이어진다");
    }


    @Test
    @DisplayName("두 가지를 물었는데 사용자가 하나만 답해도 받은 답을 넘기면 일이 이어지고, 맡은 에이전트는 답하지 않은 것을 되묻지 않고 정해 결과에 알리라는 안내를 받는다")
    void partialChatAnswerResumesAskedWork() throws Exception {
        Line line = runningLine();
        ObjectNode card = cardArguments();
        ((ArrayNode)card.path("questions")).add(json.createObjectNode().put("header", "참석 인원").put("text", "몇 명이 오나요?").put("why", "자리 수를 맞추려고 해요"));
        text(call("ask_user", card, targetToken, line.session(), line.session()));
        String root = laterTurn(line);
        ObjectNode partial = replyArguments(line, "현대카드");
        ((ArrayNode)partial.path("answers")).add(json.createArrayNode().add("사용자가 답하지 않음"));

        assertThat(text(call("agent_ask_answer", partial, sharedToken, root, root))).contains("답을 넘겼다", "다시 묻지 않는다");

        assertThat(asks.waiting(user.id(), line.conversationId())).isEmpty();
        release.countDown();
        awaitTrue(() -> stub().received().stream().anyMatch(run -> run.sessionId().equals(line.session()) && run.input().contains("결제 카드: 현대카드")),
            "일부 답을 받은 하위 작업이 같은 session 으로 이어진다");
        String resumed = stub().received().stream().map(HermesRunCommand::input).filter(input -> input.contains("결제 카드: 현대카드")).findFirst().orElseThrow();
        assertThat(resumed).contains("참석 인원: 사용자가 답하지 않음", "다시 묻지 않고 알맞게 정해", "어떻게 정했는지 결과에 적되 그것을 알려 주면 더 좁히거나 다시 하겠다는 말은 붙이지 않는다")
            .contains("사람의 확인이나 본인의 입력이 필요한 일은 답을 받은 것으로 보지 않는다", "답하지 않은 것은 사용자의 선택으로 남기지 않는다");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("사람의 일에 올라온 질문에, 예약 지시를 다시 시도한 답이 대신 답하면 이어 가는 실행은 사람이 시작하지 않은 일이 되고, 사람의 답이 넘기면 사람의 일로 남는다")
    void resumedWorkFollowsAnsweringTurn(boolean retriedSchedule) throws Exception {
        Line line = runningLine();
        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));
        String root = laterTurn(line);
        jdbc.update("UPDATE agent_execution SET from_unattended_work = ? WHERE hermes_session_id = ?", retriedSchedule, root);

        assertThat(text(call("agent_ask_answer", replyArguments(line, "현대카드"), sharedToken, root, root))).contains("답을 넘겼다");
        release.countDown();
        awaitTrue(() -> subtasks.findAll().getFirst().status() == SubtaskStatus.SUCCEEDED, "답을 받아 이어 가고 끝난다");

        DelegatedSubtask resumed = subtasks.findAll().getFirst();
        assertThat(resumed.currentExecutionId()).as("답을 받아 새로 시작한 실행").isNotEqualTo(line.executionId());
        assertThat(executions.findById(resumed.currentExecutionId()).orElseThrow().startedFromUnattendedWork(executions::findById))
            .as("이어 가는 실행").isEqualTo(retriedSchedule);
        assertThat(executions.findById(line.executionId()).orElseThrow().startedFromUnattendedWork(executions::findById))
            .as("질문을 올린 실행").isFalse();
    }


    @Test
    @DisplayName("일을 맡긴 바로 그 turn 은 사용자가 아직 답하지 않은 질문에 추측한 값을 넣지 못하고, 질문은 그대로 기다린다")
    void refusesAnswerFromTheTurnThatDelegated() throws Exception {
        Line line = runningLine();
        question(executions.findById(line.executionId()).orElseThrow().treeRootId(), line.conversationId(), user.id());
        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));

        JsonNode guessed = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, line.root(), line.root()));

        assertThat(guessed.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(asks.waiting(user.id(), line.conversationId())).hasSize(1);
    }


    @Test
    @DisplayName("질문 뒤에 온 글이라도 같은 대화에 다른 사용자가 쓴 글이나 비서가 쓴 글로 연 turn 은 답을 넘기지 못하고, 질문은 그대로 기다린다")
    void refusesTurnsOpenedByOthersAfterTheQuestion() throws Exception {
        Line line = runningLine();
        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));
        AppUser other = users.save(AppUser.of("ask-c@example.com", "다", 1L, UserRole.MEMBER));
        String byOther = McpCallSigner.newRoot();
        question(McpCallSigner.running(executions, user.id(), line.conversationId(), SHARED, byOther).id(), line.conversationId(), other.id());
        String byAssistant = McpCallSigner.newRoot();
        AgentExecution assistantTurn = McpCallSigner.running(executions, user.id(), line.conversationId(), SHARED, byAssistant);
        var said = messages.saveAndFlush(ChatMessage.fromAssistant(line.conversationId(), "국민카드로 할게요", assistantTurn.id(), Instant.now()));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", said.id(), assistantTurn.id());

        JsonNode fromOther = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, byOther, byOther));
        JsonNode fromAssistant = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, byAssistant, byAssistant));

        assertThat(fromOther.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(fromAssistant.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(asks.waiting(user.id(), line.conversationId())).hasSize(1);
    }


    @Test
    @DisplayName("사람 질문이 없는 자동 turn, 맡은 에이전트 자신, 다른 사람의 대화, 모양이 틀린 답은 질문에 답하지 못하고 질문이 그대로 남는다")
    void refusesAnswersNotGivenByTheUser() throws Exception {
        Line line = runningLine();
        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));

        JsonNode automatic = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, line.root(), line.root()));
        JsonNode bySubtask = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), targetToken, line.session(), line.session()));
        String root = laterTurn(line);
        ObjectNode two = replyArguments(line, "국민카드");
        ((ArrayNode)two.path("answers")).add(json.createArrayNode().add("하나 더"));
        JsonNode shape = refusal(call("agent_ask_answer", two, sharedToken, root, root));
        AppUser other = users.save(AppUser.of("ask-b@example.com", "나", 1L, UserRole.MEMBER));
        Conversation otherConversation = conversations.save(Conversation.startedBy(other.id(), "남의 대화",
            agents.findByCode(TARGET_CODE).orElseThrow().id(), Instant.now()));
        String otherRoot = McpCallSigner.newRoot();
        AgentExecution otherTurn = McpCallSigner.running(executions, other.id(), otherConversation.id(), SHARED, otherRoot);
        question(otherTurn.id(), otherConversation.id(), other.id());
        JsonNode notMine = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, otherRoot, otherRoot));

        assertThat(automatic.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(bySubtask.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(shape.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(shape.toString()).contains("사용자가 답하지 않은 질문에는 「사용자가 답하지 않음」 을 적어 다시 부른다");
        assertThat(notMine.path("code").asString()).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(asks.waiting(user.id(), line.conversationId())).singleElement().satisfies(ask -> {
            assertThat(ask.askId()).isEqualTo(line.executionId());
            assertThat(ask.questions().getFirst().options()).containsExactly("국민카드", "현대카드");
        });
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("6시 브리핑이 끝나거나 멈춰도 질문이 남고, 7시에 열린 대화의 질문만 묶어 알린 뒤 어느 질문에 답해도 읽음이 된다")
    void endedBriefingKeepsQuestionsAndBatchesNotices(boolean stopped) throws Exception {
        Instant seven = Instant.parse("2026-12-06T22:00:00Z");
        Instant six = seven.minusSeconds(3600);
        Instant before = clock.instant();
        clock.set(six);
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "브리핑", agentId, six));
        AgentExecution root = McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, McpCallSigner.newRoot());
        ProactiveCheck check = briefingCheck(agentId, root, six);
        Conversation deleted = conversations.save(Conversation.startedBy(user.id(), "사라질 브리핑", agentId, six));
        AgentExecution deletedRoot = McpCallSigner.running(executions, user.id(), deleted.id(), SHARED, McpCallSigner.newRoot());
        ProactiveCheck deletedCheck = briefingCheck(agentId, deletedRoot, six);
        AgentExecution deletedChild = backgroundChild(deleted, deletedRoot);
        AgentExecution first = backgroundChild(conversation, root);
        AgentExecution second = backgroundChild(conversation, root);
        AgentExecution withoutAsk = backgroundChild(conversation, root);
        jdbc.update("UPDATE agent_execution SET hermes_run_id = ? WHERE id = ?", "briefing-without-question", withoutAsk.id());
        AgentExecution ordinary = backgroundChild(conversation, null);
        List<AgentExecution> children = List.of(deletedChild, first, second, ordinary);
        try {
            for (AgentExecution child : children) {
                assertThat(text(call("ask_user", cardArguments(), targetToken, child.hermesSessionId(), child.hermesSessionId())))
                    .contains("질문을 올렸다");
            }
            assertThat(questionNotices()).as("브리핑 밖의 질문만 바로 알린다").isEqualTo(1);
            jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(six), deleted.id());
            JsonNode status = result(call("agent_status", json.createObjectNode().put("execution_id", first.id()),
                sharedToken, root.hermesSessionId(), root.hermesSessionId()));
            assertThat(status.path("ask").asString()).isEqualTo("질문 대기");
            assertThat(status.path("note").asString()).contains("나머지로 답을 마친다");
            for (String tool : List.of("memory_remember", "memory_forget", "knowledge_write", "knowledge_archive")) {
                HttpResponse<String> response = call(tool, json.createObjectNode(), targetToken, ordinary.hermesSessionId(), ordinary.hermesSessionId());
                assertThat(json.readTree(response.body()).path("result").path("isError").asBoolean()).isTrue();
                assertThat(response.body()).contains("기억을 읽기만 한다")
                    .as("기억을 바꿨다고 답하지 않게 한다").contains("저장하거나 고치거나 지우지 않았다고 결과에 적는다");
            }

            if (stopped) {
                check.stop("TIME_LIMIT", 0, 2, six);
            } else {
                check.succeed(CheckOutcome.FINDINGS, 0, 2, six);
            }
            checks.save(check);
            delegations.stopRunningChildrenOf(root.id());
            assertThat(stub().stopped()).containsExactly("briefing-without-question");
            JsonNode late = refusal(call("ask_user", cardArguments(), targetToken, withoutAsk.hermesSessionId(), withoutAsk.hermesSessionId()));
            assertThat(late.path("code").asString()).isEqualTo("STOPPING");
            assertThat(askedAt(withoutAsk.id())).isNull();

            for (AgentExecution child : children) {
                AgentExecution saved = executions.findById(child.id()).orElseThrow();
                assertThat(saved.resultDeliveredAt()).isNull();
                assertThat(saved.status()).isEqualTo(ExecutionStatus.RUNNING);
                DelegatedSubtask row = subtasks.findById(saved.subtaskId()).orElseThrow();
                assertThat(row.promoted()).isTrue();
                assertThat(row.currentExecutionId()).isEqualTo(child.id());
                jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", child.id());
            }
            scheduler.sweepOnce();
            assertThat(questionNotices()).isEqualTo(1);

            Long secondSubtaskId = executions.findById(second.id()).orElseThrow().subtaskId();
            var beforeNotice = asks.find(secondSubtaskId, second.id()).orElseThrow();
            clock.set(seven);
            scheduler.sweepOnce();
            scheduler.sweepOnce();
            assertThat(questionNotices()).as("미룬 질문 둘은 하나로 묶는다").isEqualTo(2);
            assertThat(subtasks.findAll()).filteredOn(row -> conversation.id().equals(row.conversationId()))
                .hasSize(3).allSatisfy(row -> assertThat(row.status()).isEqualTo(SubtaskStatus.PAUSED));
            assertThat(asks.find(secondSubtaskId, second.id()).orElseThrow().getNotifiedAt()).isEqualTo(seven);
            askReplies.answer(user.id(), beforeNotice, asks.content(beforeNotice).orElseThrow().answered(List.of(List.of("국민카드"))), RunOrigin.INHERITED);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'DELEGATED_QUESTION' AND read_at IS NULL",
                Long.class, user.id())).as("둘째 질문에 답하면 묶은 알림만 읽음이 된다").isEqualTo(1);
        } finally {
            for (AgentExecution child : children) {
                jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", child.id());
            }
            jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", withoutAsk.id());
            checks.deleteById(check.id());
            checks.deleteById(deletedCheck.id());
            clock.set(before);
        }
    }


    @Test
    @DisplayName("브리핑이 맡긴 일의 질문을 미룬 뒤 조용한 시간을 끄면 7시를 기다리지 않고 바로 한 번 알리고, 7시에 다시 알리지 않는다")
    void turningOffQuietHoursAsksAtOnce() throws Exception {
        Instant seven = Instant.parse("2026-12-06T22:00:00Z");
        Instant six = seven.minusSeconds(3600);
        clock.set(six);
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "브리핑", agentId, six));
        AgentExecution root = McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, McpCallSigner.newRoot());
        ProactiveCheck check = briefingCheck(agentId, root, six);
        AgentExecution child = backgroundChild(conversation, root);
        try {
            assertThat(text(call("ask_user", cardArguments(), targetToken, child.hermesSessionId(), child.hermesSessionId())))
                .contains("질문을 올렸다");
            check.succeed(CheckOutcome.FINDINGS, 0, 1, six);
            checks.save(check);
            jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", child.id());
            scheduler.sweepOnce();
            assertThat(questionNotices()).as("조용한 시간").isZero();

            quietHours.change(new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()), false, "22:00", "07:00");
            awaitTrue(() -> questionNotices() == 1, "끄자마자 질문을 알린다");

            clock.set(seven);
            scheduler.sweepOnce();
            assertThat(questionNotices()).as("7시에 다시 알리지 않는다").isEqualTo(1);
        } finally {
            jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", child.id());
            checks.deleteById(check.id());
        }
    }


    @Test
    @DisplayName("조용한 시간이 시작되기 직전에 올라온 질문은, 브리핑이 맡긴 일이면 시작 뒤에도 기기로 보내고 사람이 맡긴 일이면 보내기 직전에 다시 본다")
    void onlyBriefingQuestionSurvivesQuietHoursStart(ApplicationEvents events) {
        Instant justBefore = Instant.parse("2026-12-06T12:59:59Z");
        clock.set(justBefore);
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "브리핑", agentId, justBefore));
        AgentExecution root = McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, McpCallSigner.newRoot());
        ProactiveCheck check = briefingCheck(agentId, root, justBefore);
        AgentExecution briefing = backgroundChild(conversation, root);
        AgentExecution ordinary = backgroundChild(conversation, null);
        try {
            open(briefing, "브리핑 질문");
            open(ordinary, "사람 질문");

            assertThat(events.stream(NotificationCreated.class).filter(event -> event.userId().equals(user.id())))
                .extracting(NotificationCreated::body, NotificationCreated::quietChecked)
                .containsExactly(tuple("브리핑 질문", true), tuple("사람 질문", false));
        } finally {
            jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id IN (?, ?)", briefing.id(), ordinary.id());
            checks.deleteById(check.id());
        }
    }


    private void open(AgentExecution execution, String header) {
        AskContent content = AskContent.of(List.of(new AskContent.Question(header, "어느 카드인가요?", "카드가 둘이에요", false, List.of(), null)));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> assertThat(askOpening.open(execution.id(), content)).isTrue());
    }


    private ProactiveCheck briefingCheck(Long agentId, AgentExecution root, Instant at) {
        ProactiveCheck check = ProactiveCheck.started(user.id(), agentId, root.conversationId(), CheckTrigger.BRIEFING, true, at);
        check.attachRoot(root.id(), root.hermesSessionId());
        return checks.save(check);
    }


    private AgentExecution backgroundChild(Conversation conversation, AgentExecution root) {
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        return executions.save(AgentExecution.builder().userId(user.id()).agentId(agentId).conversationId(conversation.id())
            .profileName(TARGET_PROFILE).hermesSessionId(McpCallSigner.newRoot()).delegationKey("ask-" + UUID.randomUUID())
            .parentExecutionId(root == null ? null : root.id()).rootExecutionId(root == null ? null : root.id())
            .costMode(CostMode.API).status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
    }


    private long questionNotices() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'DELEGATED_QUESTION'", Long.class, user.id());
    }


    /** 결제 카드가 둘인 가계부 일의 질문이다. 왜 묻는지와 권장, 권장 이유를 갖춘다. */
    private ObjectNode cardArguments() {
        ObjectNode question = json.createObjectNode().put("header", "결제 카드").put("text", "어느 카드 결제만 넣을까요?")
            .put("why", "결제 카드가 둘이에요. 가계부에 어느 쪽을 넣을지 정해야 해요").put("reason", "생활비는 국민카드로 내고 있어요");
        ArrayNode options = json.createArrayNode()
            .add(json.createObjectNode().put("label", "국민카드").put("recommended", true))
            .add(json.createObjectNode().put("label", "현대카드"));
        question.set("options", options);
        ObjectNode arguments = json.createObjectNode();
        arguments.set("questions", json.createArrayNode().add(question));
        return arguments;
    }


    private ObjectNode replyArguments(Line line, String answer) {
        ObjectNode arguments = json.createObjectNode().put("work_id", subtasks.findById(line.subtaskId()).orElseThrow().workId()).put("ask_id", line.executionId());
        arguments.set("answers", json.createArrayNode().add(json.createArrayNode().add(answer)));
        return arguments;
    }


    /** 질문이 올라온 뒤 사용자가 새로 보낸 글의 turn 이다. 그 turn 의 root session 을 준다. */
    @Test
    @DisplayName("질문 뒤에 비서의 제안을 눌러 연 turn 은 사용자가 답한 것이 아니라 답을 넘기지 못하고, 질문은 그대로 기다린다")
    void refusesProposalStartText() throws Exception {
        Line line = runningLine();
        text(call("ask_user", cardArguments(), targetToken, line.session(), line.session()));
        String root = laterTurn(line);
        String offered = "국민카드로 결제해 줘";
        var pressed = messages.saveAndFlush(ChatMessage.fromUser(line.conversationId(), user.id(), offered, Instant.now()).withSentParts(
            new SentParts(List.of(new SentParts.Part(1L, offered.length(), Instant.now(), null, ResumeRef.proposal(UUID.randomUUID()))))));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE hermes_session_id = ?", pressed.id(), root);

        JsonNode refused = refusal(call("agent_ask_answer", replyArguments(line, "국민카드"), sharedToken, root, root));

        assertThat(refused.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(asks.waiting(user.id(), line.conversationId())).hasSize(1);
    }


    private String laterTurn(Line line) {
        String root = McpCallSigner.newRoot();
        question(McpCallSigner.running(executions, user.id(), line.conversationId(), SHARED, root).id(), line.conversationId(), user.id());
        return root;
    }


    private void question(Long executionId, Long conversationId, Long userId) {
        var question = messages.saveAndFlush(ChatMessage.fromUser(conversationId, userId, "현대카드로 해 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), executionId);
    }


    private Timestamp askedAt(Long executionId) {
        return jdbc.queryForObject("SELECT asked_at FROM agent_execution WHERE id = ?", Timestamp.class, executionId);
    }


    /** 사람 turn 이 {@code agent_delegate} 로 맡긴 하위 작업 하나가 대역 Hermes 에 붙잡혀 도는 줄이다. */
    private Line runningLine() throws Exception {
        String root = McpCallSigner.newRoot();
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "맡기기", agentId, Instant.now()));
        McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
        long workId = result(call("agent_delegate", json.createObjectNode().put("agent_code", TARGET_CODE).put("task", "결제 내역을 가계부에 넣어 줘"),
            sharedToken, root, root)).path("work_id").asLong();
        awaitTrue(() -> {
            DelegatedSubtask line = subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
            return line.status() == SubtaskStatus.RUNNING && line.currentExecutionId() != null
                && executions.findById(line.currentExecutionId()).map(row -> row.status() == ExecutionStatus.RUNNING).orElse(false);
        }, "하위 작업이 돈다");
        DelegatedSubtask line = subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
        return new Line(line.id(), line.currentExecutionId(), line.runtimeSessionId(), root, conversation.id());
    }


    private HttpResponse<String> call(String tool, ObjectNode arguments, String token, String root, String session) throws Exception {
        ObjectNode sent = arguments.deepCopy();
        sent.set("_fos_ctx", McpCallSigner.context(token, tool, root, session, "call_" + UUID.randomUUID()));
        ObjectNode params = json.createObjectNode();
        params.put("name", tool);
        params.set("arguments", sent);
        ObjectNode request = json.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);
        return client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }


    private String text(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isFalse();
        return result.path("content").get(0).path("text").asString();
    }


    private JsonNode result(HttpResponse<String> response) {
        return json.readTree(text(response));
    }


    private JsonNode refusal(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isTrue();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private static void awaitTrue(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(what + " 를 10초 안에 보지 못했다");
            }
            Thread.sleep(20);
        }
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private static HermesRunResult completed(HermesRunCommand command) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "completed", "지금까지 결제 내역 두 건을 읽었어요",
            "example-model", "example-provider", new TokenUsage(3L, 0L, 2L, 5L));
    }


    /** 도는 하위 작업 줄과 그 실행, 그 일을 맡긴 대화 turn 의 루트 session 이다. */
    private record Line(Long subtaskId, Long executionId, String session, String root, Long conversationId) {
    }
}
