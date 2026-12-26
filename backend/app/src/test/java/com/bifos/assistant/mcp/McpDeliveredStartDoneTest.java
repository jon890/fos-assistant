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
import com.bifos.assistant.chat.delivery.application.dto.DeliveryAttemptRef;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.chat.turn.application.DeliveredStarts;
import com.bifos.assistant.followup.application.service.FollowUpChatStarts;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    DeliveredStarts deliveredStarts;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    FollowUpService followUpService;

    @Autowired
    FollowUpRepository followUps;

    @Autowired
    FollowUpChatStarts chatStarts;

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


    @Test
    @DisplayName("대화에서 부탁해 내린 제안의 일을 맡긴 결과가 자동으로 오면 단추로 시작한 일과 같게 그 할 일만 끝내고, 되돌린 제안은 끝내지 못한다")
    void finishesSuggestionStartedInChat() throws Exception {
        String text = "공과금 좀 확인해 줘";
        AgentExecution answer = asked(messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), text, Instant.now())));
        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
        jdbc.update("UPDATE follow_up SET status = 'PROPOSED' WHERE user_id = ?", dad.id());
        assertThat(chatStarts.start(owner, conversation.id(), answer.id(), bill)).isPresent();
        assertThat(chatStarts.start(owner, conversation.id(), answer.id(), book)).isPresent();
        chatStarts.undo(owner, book, answer.id());
        AgentExecution result = delegated(answer, ExecutionStatus.SUCCEEDED);

        assertThat(sectionOf(result)).contains("follow-up:" + bill + " 보낸 글: \"" + text + "\"").doesNotContain(book.toString());
        String root = delivering(result);
        assertThat(text(done(root, "follow-up:" + book))).contains("not_directed");
        assertThat(text(done(root, "follow-up:" + bill))).contains("\"status\":\"done\"");
        assertStatuses(FollowUpStatus.DONE, FollowUpStatus.PROPOSED, FollowUpStatus.PROPOSED);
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
    @DisplayName("비서가 낸 제안의 「지금 바로 진행하기」 로 시작한 일의 결과가 자동으로 오면 바로 끝내지 않고 확인 카드를 만든다")
    void confirmsWhenStartedFromProposal() throws Exception {
        Instant now = Instant.now();
        String text = "공과금을 확인해 줘";
        ChatMessage start = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), text, now)
            .withSentParts(new SentParts(List.of(new SentParts.Part(1L, text.length(), now, null, ResumeRef.proposal(bill))))));
        String root = delivering(delegated(asked(start), ExecutionStatus.SUCCEEDED));

        assertThat(text(done(root, OTHER))).contains("not_directed");
        assertThat(text(done(root, "follow-up:" + bill))).contains("\"status\":\"confirm\"");

        assertStatuses(FollowUpStatus.OPEN, FollowUpStatus.OPEN, FollowUpStatus.OPEN);
    }


    @ParameterizedTest(name = "더 부른 도구 {0}")
    @CsvSource(nullValues = "없음", value = {"없음, done", "web_search, confirm", "skill_view, confirm"})
    @DisplayName("맡은 에이전트가 스킬 목록과 결과 보고만 불렀으면 카드 없이 끝내고, 웹이나 스킬 본문을 더 읽었으면 확인 카드를 만든다")
    void finishesAfterRoutineTools(String more, String status) throws Exception {
        AgentExecution child = delegated(startedBy(bill), ExecutionStatus.SUCCEEDED);
        List<String> called = new ArrayList<>(List.of("skills_list", "mcp__fos_assistant__agent_report"));
        if (more != null) {
            called.add(1, more);
        }
        for (String tool : called) {
            events.save(ExecutionEvent.builder().executionId(child.id()).sequence(called.indexOf(tool) + 1).eventType(ExecutionEventType.TOOL_STARTED)
                .toolName(tool).occurredAt(Instant.now()).build());
        }

        assertThat(text(done(delivering(child), BILL))).contains("\"status\":\"" + status + "\"");

        assertStatuses("done".equals(status) ? FollowUpStatus.DONE : FollowUpStatus.OPEN, FollowUpStatus.OPEN, FollowUpStatus.OPEN);
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND subject_type = 'FOLLOW_UP_CONFIRM' AND event_type = 'SURFACED'",
            Integer.class, dad.id())).isEqualTo("done".equals(status) ? 0 : 1);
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
        AgentExecution firstDelivery = runOf(first);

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
    @DisplayName("시작한 일의 선택 카드에 답하면서 다른 제안을 대화에서 시작했으면 맡긴 결과로 앞 할 일과 그 제안을 모두 끝낼 수 있다")
    void keepsEarlierStartWhenAnswerStartsSuggestion() throws Exception {
        AgentExecution started = startedBy(bill);
        ChatMessage card = messages.save(ChatMessage.fromAssistant(conversation.id(),
            "골라 주세요.\n<ask>\n<question header=\"달\">어느 달을 볼까요?</question>\n<option>이번 달</option>\n<option>지난달</option>\n</ask>",
            started.id(), Instant.now()));
        AgentExecution answered = asked(messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "이번 달", Instant.now())
            .replyTo(new ReplyRef(card.id(), null, null))));
        jdbc.update("UPDATE follow_up SET status = 'PROPOSED' WHERE user_id = ? AND title = ?", dad.id(), followUps.findByPublicIdAndUserId(book, dad.id()).orElseThrow().title());
        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
        assertThat(chatStarts.start(owner, conversation.id(), answered.id(), book)).isPresent();
        AgentExecution first = delegated(started, ExecutionStatus.SUCCEEDED);
        AgentExecution second = delegated(answered, ExecutionStatus.SUCCEEDED);

        assertThat(sectionOf(second)).contains("follow-up:" + bill, "follow-up:" + book);
        assertThat(sectionOf(first)).contains("follow-up:" + bill).doesNotContain(book.toString());
        assertThat(sectionOf(second, first)).as("두 길의 결과가 한 번에 와도 모두 남는다").contains("follow-up:" + bill, "follow-up:" + book);
        AgentExecution again = delegated(runOf(delivering(second, first)), ExecutionStatus.SUCCEEDED);
        String root = delivering(again);
        assertThat(text(done(root, "follow-up:" + bill))).contains("\"status\":\"done\"");
        assertThat(text(done(root, "follow-up:" + book))).contains("\"status\":\"done\"");
        assertStatuses(FollowUpStatus.DONE, FollowUpStatus.DONE, FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("나눠 맡긴 일은 하위 작업이 모두 끝나야 시작한 할 일을 끝내고, 건너뛴 줄이 있으면 끝내지 못한다")
    void judgesEverySubtaskOfWork() throws Exception {
        AgentExecution started = startedBy(bill);
        assertRefused(deliveringWork(work(started, SubtaskStatus.SUCCEEDED, SubtaskStatus.SKIPPED)));

        String root = deliveringWork(work(started, SubtaskStatus.SUCCEEDED, SubtaskStatus.SUCCEEDED));

        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
    }


    @Test
    @DisplayName("맡긴 일이 둘이라 결과가 따로 오면 첫 결과에서 끝낸 할 일은 둘째 결과의 구역에 없고, 불러도 이미 끝났다고 답한다")
    void tellsAlreadyClosedOnSecondResult() throws Exception {
        AgentExecution started = startedBy(bill);
        assertThat(text(done(delivering(delegated(started, ExecutionStatus.SUCCEEDED)), BILL))).contains("\"status\":\"done\"");
        AgentExecution second = delegated(started, ExecutionStatus.SUCCEEDED);

        assertThat(sectionOf(second)).isEmpty();
        String root = delivering(second);
        assertThat(text(done(root, "follow-up:" + bill))).contains("already_closed").doesNotContain("not_directed");
        assertThat(text(done(root, BILL))).contains("already_closed");
        assertThat(text(done(root, OTHER))).contains("not_directed");
        assertStatuses(FollowUpStatus.DONE, FollowUpStatus.OPEN, FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("합쳐진 시작에서 지운 할 일은 구역에서 빠지고 이미 지워졌다고 답하며, 남은 할 일은 자기 글과 함께 적힌다")
    void leavesDeletedFollowUpOut() throws Exception {
        AgentExecution result = delegated(startedBy(bill, book), ExecutionStatus.SUCCEEDED);
        jdbc.update("DELETE FROM follow_up WHERE id = ?", followUps.findByPublicIdAndUserId(bill, dad.id()).orElseThrow().id());

        assertThat(sectionOf(result)).contains("follow-up:" + book + " 보낸 글: \"시작 글 " + book + "\"").doesNotContain(bill.toString());
        assertThat(text(done(delivering(result), "follow-up:" + bill))).contains("already_closed");
    }


    @Test
    @DisplayName("합친 글의 경계가 본문과 맞지 않으면 구역에 글을 빼고 할 일의 key 만 적는다")
    void writesKeysOnlyWhenBoundariesMismatch() {
        ChatMessage message = startMessage(conversation, dad, bill, book);
        AgentExecution result = delegated(asked(message), ExecutionStatus.SUCCEEDED);
        SentParts wrong = new SentParts(message.sentParts().parts().stream()
            .map(part -> new SentParts.Part(part.pendingId(), part.length() + 1, part.sentAt(), null, part.resume())).toList());
        jdbc.update("UPDATE chat_message SET sent_parts = ? WHERE id = ?", wrong.encode(), message.id());

        assertThat(sectionOf(result)).contains("follow-up:" + bill + "\n", "follow-up:" + book + "\n").doesNotContain("시작 글");
    }


    @Test
    @DisplayName("결과 답이 띄운 로그인 카드를 마치고 질문 없이 이어 간 실행과 그 실행이 맡긴 일의 결과는 시작한 할 일만 끝낸다")
    void followsLoginContinuation() throws Exception {
        AgentExecution answer = runOf(delivering(delegated(startedBy(bill), ExecutionStatus.SUCCEEDED)));
        String continued = continuing(answer);

        assertThat(text(done(continued, OTHER))).contains("not_directed");
        String root = delivering(delegated(runOf(continued), ExecutionStatus.SUCCEEDED));
        assertThat(text(done(root, OTHER))).contains("not_directed");
        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
        assertThat(text(done(continued, BILL))).contains("already_closed");
        assertThat(text(done(continuing(answer), OTHER))).contains("not_directed");
    }


    @Test
    @DisplayName("시작한 일이 띄운 카드를 마치고 질문 없이 이어 간 실행은 그 할 일을 바로 끝낸다")
    void finishesInContinuation() throws Exception {
        String continued = continuing(startedBy(bill));

        assertThat(text(done(continued, BILL))).contains("\"status\":\"done\"");
    }


    @Test
    @DisplayName("결과 답이 띄운 결제 카드의 단추로 보낸 글이 맡긴 일의 결과도 시작한 할 일을 끝내고, 다른 사용자의 실행을 적은 카드 글은 거절한다")
    void followsPaymentCardMessage() throws Exception {
        AgentExecution answer = runOf(delivering(delegated(startedBy(bill), ExecutionStatus.SUCCEEDED)));
        AppUser mom = user("엄마");
        AgentExecution moms = executions.save(run(null, ExecutionStatus.SUCCEEDED).userId(mom.id()).build());
        assertRefused(delivering(delegated(asked(cardMessage(moms.id())), ExecutionStatus.SUCCEEDED)));

        String root = delivering(delegated(asked(cardMessage(answer.id())), ExecutionStatus.SUCCEEDED));

        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
    }


    @Test
    @DisplayName("로그인이나 결제 카드를 그만둔 뒤의 마무리 답과 그 답이 맡긴 일의 결과는 할 일을 끝내지 못하고, 같은 카드를 마치고 이어 간 실행은 끝낸다")
    void refusesAfterStoppedCard() throws Exception {
        AgentExecution loginCard = startedBy(bill);
        AgentExecution paymentCard = runOf(delivering(delegated(startedBy(bill), ExecutionStatus.SUCCEEDED)));

        for (AgentExecution card : List.of(loginCard, paymentCard)) {
            String closing = stopping(card);
            assertRefused(closing);
            assertRefused(delivering(delegated(runOf(closing), ExecutionStatus.SUCCEEDED)));
            assertRefused(continuing(runOf(closing)));
        }

        assertThat(text(done(continuing(paymentCard), BILL))).contains("\"status\":\"done\"");
    }


    @Test
    @DisplayName("실패한 전달을 다시 전달해도 같은 구역을 받고 끝낼 수 있으며, 실패한 첫 시도가 맡긴 일의 결과도 시작한 할 일로 이어진다")
    void followsRetriedDelivery() throws Exception {
        AgentExecution result = delegated(startedBy(bill), ExecutionStatus.SUCCEEDED);
        String first = McpCallSigner.newRoot();
        AgentExecution firstRun = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, first);
        DeliveryAttemptRef attempt = deliveries.open(conversation.id(), itemsOf(result), null, Instant.now());
        deliveries.attachExecution(attempt, firstRun.id());
        AgentExecution fromFirst = delegated(firstRun, ExecutionStatus.SUCCEEDED);
        deliveries.finish(attempt, DeliveryAttemptStatus.FAILED, "HERMES_RUN_FAILED");
        String retried = McpCallSigner.newRoot();
        AgentExecution retriedRun = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, retried);
        deliveries.attachExecution(deliveries.claimRetry(attempt.deliveryId(), null, Instant.now()), retriedRun.id());

        assertThat(deliveries.itemsOf(attempt.deliveryId())).isEqualTo(itemsOf(result));
        assertThat(sectionOf(result)).contains("follow-up:" + bill);
        assertThat(sectionOf(fromFirst)).contains("follow-up:" + bill);
        assertThat(text(done(retried, BILL))).contains("\"status\":\"done\"");
        assertThat(text(done(delivering(fromFirst), BILL))).contains("already_closed");
    }


    @ParameterizedTest(name = "바깥 글을 {0}일 전에 읽음, 사건 빠짐 {1}")
    @CsvSource({"3, false, confirm", "5, false, done", "3, true, confirm", "5, true, done"})
    @DisplayName("기본 대화에서 앞 session 보다 먼저 시작한 일의 결과를 다시 전달하면 그 시작 뒤에 읽은 바깥 글이나 빠진 사건으로 확인 카드를 만든다")
    void looksBackToStartInRoom(int daysAgo, boolean missed, String status) throws Exception {
        Instant now = Instant.now();
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "기본 대화", agent.id(), now.minus(Duration.ofDays(9))));
        AgentExecution reader = executions.save(run(null, ExecutionStatus.SUCCEEDED).startedAt(now.minus(Duration.ofDays(daysAgo))).build());
        if (missed) {
            jdbc.update("UPDATE agent_execution SET event_observation = 'INCOMPLETE' WHERE id = ?", reader.id());
        } else {
            events.save(ExecutionEvent.builder().executionId(reader.id()).sequence(1).eventType(ExecutionEventType.TOOL_STARTED)
                .toolName("web_search").occurredAt(now).build());
        }
        ChatMessage start = startMessageAt(conversation, dad, now.minus(Duration.ofDays(4)), bill);
        AgentExecution started = executions.save(run(null, ExecutionStatus.SUCCEEDED).startedAt(now.minus(Duration.ofDays(4))).build());
        questions.link(started.id(), start.id());
        AgentExecution child = executions.save(run(started, ExecutionStatus.SUCCEEDED).startedAt(now.minus(Duration.ofDays(4))).build());
        executions.save(run(null, ExecutionStatus.SUCCEEDED).startedAt(now.minus(Duration.ofDays(1))).build());
        String root = McpCallSigner.newRoot();
        AgentExecution today = executions.save(run(null, ExecutionStatus.RUNNING).hermesSessionId(root).build());
        deliveries.attachExecution(deliveries.open(conversation.id(), itemsOf(child), null, now), today.id());
        conversation.assignNewSession(root);
        conversation = conversations.save(conversation);

        assertThat(text(done(root, BILL))).contains("\"status\":\"" + status + "\"");
    }


    @Test
    @Timeout(60)
    @DisplayName("결과를 둘씩 전한 답이 여러 단계 이어져도 같은 실행을 한 번만 따라가 시작한 할 일을 찾는다")
    void followsLongChainOnce() throws Exception {
        AgentExecution origin = startedBy(bill);
        String root = null;
        for (int step = 0; step < 24; step++) {
            root = delivering(delegated(origin, ExecutionStatus.SUCCEEDED), delegated(origin, ExecutionStatus.SUCCEEDED));
            origin = runOf(root);
        }

        assertThat(text(done(root, BILL))).contains("\"status\":\"done\"");
    }


    private String sectionOf(AgentExecution... results) {
        return deliveredStarts.sectionOf(dad.id(), conversation.id(), itemsOf(results));
    }


    /** 로그인 카드를 마친 뒤 그 실행을 질문 없이 이어 가는 실행의 root session 이다. */
    private String continuing(AgentExecution origin) {
        String root = McpCallSigner.newRoot();
        questions.continueFrom(McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root).id(), origin.id());
        return root;
    }


    /** 그 실행이 띄운 카드에서 일을 그만둔 뒤 마무리 답을 쓰는 실행의 root session 이다. */
    private String stopping(AgentExecution origin) {
        String root = McpCallSigner.newRoot();
        questions.stopFrom(McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root).id(), origin.id());
        return root;
    }


    /** 그 실행이 띄운 카드의 단추가 보낸 글이다. */
    private ChatMessage cardMessage(Long originExecutionId) {
        String text = "결제를 마쳤어요. 이어서 해 주세요";
        return messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), text, Instant.now()).withSentParts(new SentParts(List.of(
            new SentParts.Part(1L, text.length(), Instant.now(), null, null, null, true, null, originExecutionId)))));
    }


    private AgentExecution runOf(String root) {
        return executions.findAll().stream().filter(run -> root.equals(run.hermesSessionId())).findFirst().orElseThrow();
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
        return startMessageAt(in, sender, Instant.now(), ids);
    }


    private ChatMessage startMessageAt(Conversation in, AppUser sender, Instant at, UUID... ids) {
        List<SentParts.Part> parts = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (UUID id : ids) {
            String text = "시작 글 " + id;
            texts.add(text);
            parts.add(new SentParts.Part(parts.size() + 1L, text.length(), Instant.now(), null, ResumeRef.followUp(id)));
        }
        return messages.save(ChatMessage.fromUser(in.id(), sender.id(), String.join("\n\n", texts), at).withSentParts(new SentParts(parts)));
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
        return delivering(itemsOf(results));
    }


    private static List<DeliveryItemRef> itemsOf(AgentExecution... results) {
        return Stream.of(results)
            .map(result -> new DeliveryItemRef(ResultDeliveryRecorder.DELEGATION_SOURCE, String.valueOf(result.id()))).toList();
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
