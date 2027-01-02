package com.bifos.assistant.mcp;

import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import org.junit.jupiter.params.provider.EnumSource;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.chat.turn.application.dto.AnswerSaved;
import org.springframework.context.ApplicationEventPublisher;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.agent.domain.type.CostMode;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.StreamSupport;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 사용자가 직접 시킨 할 일을 바로 만들고 끝내는 계약을 확인한다(스펙 service-concepts REQ11, REQ12, REQ17, REQ18).
 * 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR3 할 일과 기억 도구」 가 갖는다.
 */
@BackendIntegrationTest
class McpFollowUpDirectToolTest {
    private static final String PROFILE = "mcp-follow-up-direct";
    private static final String PROPOSE = "follow_up_propose";
    private static final String DONE = "follow_up_done";
    private static final String TITLE = "병원 예약 4471";
    private static final String OTHER_TITLE = "약 타기 2290";
    private static final String OPENED = "할 일로 적었다. 바로 챙긴다. 답에 /todo 링크를 붙인다.";
    private static final String HABIT_CHECK = "공통 지침의 이어서 할 일 절에 비춰 본다";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    ExecutionDeliveryWriter deliveryWriter;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    FollowUpRepository followUps;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    TransactionTemplate answerTransactions;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    FollowUpStartDetails startDetails;

    @Autowired
    FollowUpService followUpService;

    @Autowired
    FollowUpChatStarts chatStarts;

    @Autowired
    BrowserToolSites toolDetails;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private Agent agent;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;
    private Conversation room;
    private String dayBefore;
    private String yesterday;


    private void saveAnswer(AgentExecution answer) {
        answerTransactions.executeWithoutResult(status -> {
            answer.markSucceeded("provider", "model", Instant.now(), answer.hermesSessionId());
            executions.save(answer);
            messages.save(ChatMessage.fromAssistant(answer.conversationId(), "처리했어요", answer.id(), Instant.now()));
            publisher.publishEvent(new AnswerSaved(answer.id(), dad.id(), answer.conversationId()));
        });
    }


    @BeforeEach
    void setUp() {
        dad = user("아빠");
        token = tokens.issue(PROFILE, "follow-up-direct").rawToken();
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(dad.id(), "할 일 대화", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
    }


    @Test
    @DisplayName("사람이 보낸 메시지가 시킨 할 일은 바로 챙기는 상태로 요청자의 것이 된다")
    void opensFollowUpRequestedByHumanTurn() throws Exception {
        askedByHuman();

        JsonNode result = call(PROPOSE, requested(TITLE));

        assertThat(text(result)).startsWith(OPENED).contains(HABIT_CHECK);
        assertThat(isError(result)).isFalse();
        FollowUp row = onlyRow();
        assertThat(row.status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(row.userId()).isEqualTo(dad.id());
        assertThat(row.conversationId()).isEqualTo(conversation.id());
        assertThat(followUpService.list(current(dad))).extracting(snapshot -> snapshot.title()).containsExactly(TITLE);
    }


    @Test
    @DisplayName("시켰다는 표시가 없으면 사람이 보낸 메시지에서도 제안으로 남는다")
    void proposesWhenNotRequested() throws Exception {
        askedByHuman();

        call(PROPOSE, suggested(TITLE));

        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("사람이 보낸 글로 시작한 실행이 제안을 대화에서 시작했다고 내리면 그 제안만 받아들임으로 남고, 일을 마치면 같은 key 로 끝난다")
    void startsSuggestionInChat() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        call(PROPOSE, suggested(OTHER_TITLE));
        UUID id = rows().getFirst().publicId();

        JsonNode started = call(DONE, startedInChat("follow-up:" + id));

        assertThat(isError(started)).as(text(started)).isFalse();
        assertThat(text(started)).contains("\"status\":\"started\"", TITLE);
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.OPEN, FollowUpStatus.PROPOSED);
        assertThat(jdbc.queryForList("SELECT event_type FROM decision_feedback_event WHERE user_id = ? AND subject_key = ? AND actor = 'USER'",
            String.class, dad.id(), "follow_up:" + id)).containsExactly("ACCEPTED");

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", "follow-up:" + id)))).contains("\"status\":\"done\"");
        assertThat(rows().getFirst().status()).isEqualTo(FollowUpStatus.OPEN);
        saveAnswer(run);
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.DONE, FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("제목으로는 제안을 내리지 않고, 남의 제안과 챙기던 할 일도 내리지 않는다")
    void startsOnlyOwnSuggestionByKey() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        AppUser mom = user("엄마");
        FollowUp moms = followUps.save(FollowUp.proposed(mom.id(), null, null, TITLE, FollowUpService.titleKey(TITLE), null, false, Instant.now()));
        UUID tracked = followUpService.create(current(dad), new NewFollowUp(OTHER_TITLE, null, false, null)).publicId();

        for (String reference : List.of(TITLE, moms.publicId().toString(), tracked.toString(), UUID.randomUUID().toString())) {
            JsonNode result = call(DONE, startedInChat(reference));
            assertThat(isError(result)).as(reference).isTrue();
            assertThat(text(result)).contains("not_found", "부탁한 일을 계속한다").doesNotContain("follow_up_list", ToolFailureText.ASK_USER);
        }

        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.PROPOSED, FollowUpStatus.OPEN);
        assertThat(followUps.findById(moms.id()).orElseThrow().status()).isEqualTo(FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("예약 작업의 실행과 비서가 쓴 제안의 시작 글로 시작한 실행은 제안을 대화에서 시작했다고 내리지 못한다")
    void refusesStartWithoutPersonsMessage() throws Exception {
        Instant now = Instant.now();
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "책 반납을 알려 줘", now)
            .withSentParts(new SentParts(List.of(new SentParts.Part(1L, 10, now, null, ResumeRef.proposal(UUID.randomUUID()))))));
        call(PROPOSE, suggested(TITLE));
        String key = "follow-up:" + onlyRow().publicId();
        assertThat(text(call(DONE, startedInChat(key)))).contains("not_directed");

        deliveryWriter.markUnattended(run.id());
        assertThat(text(call(DONE, startedInChat(key)))).contains("not_directed");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("같은 제목의 제안이 있으면 새로 만들지 않고 그 제안을 받아들인다")
    void acceptsExistingProposal() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));

        JsonNode result = call(PROPOSE, requested(TITLE));

        assertThat(text(result)).startsWith(OPENED).contains(HABIT_CHECK);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("사람이 보낸 메시지의 대화가 바깥 글을 읽었으면 시킨 할 일도 제안으로 남는다")
    void proposesWhenConversationReadOutsideText() throws Exception {
        askedByHuman();
        toolStarted(run.id(), "web_search");

        JsonNode result = call(PROPOSE, requested(TITLE));

        assertThat(isError(result)).isFalse();
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.PROPOSED);
        assertThat(followUpService.list(current(dad))).singleElement()
            .satisfies(each -> assertThat(each.proposal()).as("사용자가 시킨 할 일은 받아들일지 묻는 카드다").isNull());
    }


    @Test
    @DisplayName("저장한 계좌의 세 도구만 부른 대화에서는 시킨 할 일을 바로 적고, 끝내 달라고 하면 확인 카드 없이 바로 끝낸다")
    void accountToolsKeepDirectFollowUps() throws Exception {
        askedByHuman();
        toolStarted(run.id(), "mcp__fos_assistant__account_list");
        toolStarted(run.id(), "mcp__fos_assistant__account_save");
        toolStarted(run.id(), "mcp__fos_assistant__account_card");

        assertThat(isError(call(PROPOSE, requested(TITLE)))).isFalse();
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);

        assertThat(isError(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE))))).isFalse();
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("비서가 쓴 제안의 시작 글로 시작한 대화에서 끝내 달라고 하면 바로 끝내지 않고 확인 카드를 만든다")
    void confirmsWhenConversationStartedFromProposal() throws Exception {
        askedByHuman();
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        Instant now = Instant.now();
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "책 반납을 알려 줘", now)
            .withSentParts(new SentParts(List.of(new SentParts.Part(1L, 10, now, null, ResumeRef.proposal(UUID.randomUUID()))))));

        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));

        assertThat(text(result)).contains("\"status\":\"confirm\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화에 누르지 않은 제안이 셋이면 스스로 낸 제안은 거절하고, 직접 시킨 할 일은 제안 카드로 만든다")
    void requestedFollowUpPassesConversationCap() throws Exception {
        askedByHuman();
        toolStarted(run.id(), "web_search");
        fillProposals();

        JsonNode inferred = call(PROPOSE, suggested(OTHER_TITLE));
        assertThat(isError(inferred)).isTrue();
        assertThat(text(inferred)).contains("제안이 많다");
        assertThat(rows()).hasSize(3);

        JsonNode asked = call(PROPOSE, requested(TITLE));

        assertThat(isError(asked)).as(text(asked)).isFalse();
        assertThat(rows()).hasSize(4).allMatch(row -> row.status() == FollowUpStatus.PROPOSED);
        assertThat(rows().getLast().title()).isEqualTo(TITLE);
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화에서 거절한 제목은 스스로 다시 내면 거절하고, 직접 다시 시키면 제안 카드로 만든다")
    void requestedFollowUpPassesRejectedCooldown() throws Exception {
        askedByHuman();
        toolStarted(run.id(), "web_search");
        call(PROPOSE, requested(TITLE));
        followUpService.reject(current(dad), onlyRow().publicId());

        JsonNode again = call(PROPOSE, suggested(TITLE));
        assertThat(isError(again)).isTrue();
        assertThat(text(again)).contains("이 할 일을 거절했다");
        assertThat(rows()).hasSize(1);

        assertThat(isError(call(PROPOSE, requested(TITLE)))).isFalse();
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.REJECTED, FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화에서 한 실행이 직접 시킨 할 일이라며 셋을 내면 셋째는 적지 않았다는 실패 결과다")
    void requestedProposalsKeepRunCap() throws Exception {
        askedByHuman();
        toolStarted(run.id(), "web_search");
        assertThat(isError(call(PROPOSE, requested(TITLE + " 1")))).isFalse();
        assertThat(isError(call(PROPOSE, requested(TITLE + " 2")))).isFalse();

        JsonNode over = call(PROPOSE, requested(TITLE + " 3"));

        assertThat(isError(over)).isTrue();
        assertThat(text(over)).contains("이번 답에서 이미 제안을 많이 냈다", "더 적지 않았다");
        assertThat(rows()).hasSize(2).allMatch(row -> row.status() == FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("예약 작업이 다른 에이전트에 맡긴 실행은 직접 시킨 할 일이라고 해도 거절한 제목을 다시 내지 못하고 대화의 제안 상한을 지킨다")
    void scheduledDelegateCannotClaimRequest() throws Exception {
        askedByHuman();
        toolStarted(run.id(), "web_search");
        call(PROPOSE, requested(TITLE));
        followUpService.reject(current(dad), onlyRow().publicId());
        String childRoot = McpCallSigner.newRoot();
        AgentExecution child = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, childRoot);
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE, parent_execution_id = ? WHERE id = ?", run.id(), child.id());

        JsonNode declined = call(PROPOSE, suggested(TITLE).put("requested", true), childRoot);
        assertThat(isError(declined)).isTrue();
        assertThat(text(declined)).contains("이 할 일을 거절했다");

        fillProposals();
        JsonNode full = call(PROPOSE, suggested(OTHER_TITLE).put("requested", true), childRoot);
        assertThat(isError(full)).isTrue();
        assertThat(text(full)).contains("제안이 많다");
        assertThat(rows()).hasSize(4);
    }


    @Test
    @DisplayName("예약 작업의 실행이 바깥 글을 읽고 만든 지시문의 할 일은 바로 챙기는 상태다")
    void opensFollowUpRequestedByScheduledRun() throws Exception {
        deliveryWriter.markUnattended(run.id());
        toolStarted(run.id(), "mcp__gmail__search");

        JsonNode result = call(PROPOSE, requested(TITLE));

        assertThat(text(result)).isEqualTo(OPENED);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("예약 작업의 지시를 사람이 다시 시도한 답은 할 일을 바로 적어도 이어서 할 일 절을 보라는 말을 받지 않는다")
    void retriedScheduledQuestionGetsNoHabitCheck() throws Exception {
        askedByHuman();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", run.id());

        assertThat(text(call(PROPOSE, requested(TITLE)))).isEqualTo(OPENED);
    }


    @Test
    @DisplayName("질문을 올려 따로 도는 하위 작업은 사람의 질문에 연결돼 있어도 이어서 할 일 절을 보라는 말을 받지 않는다")
    void subtaskRunGetsNoHabitCheck() throws Exception {
        askedByHuman();
        jdbc.update("UPDATE agent_execution SET subtask_id = 4471 WHERE id = ?", run.id());

        assertThat(text(call(PROPOSE, requested(TITLE)))).doesNotContain(HABIT_CHECK);
    }


    @Test
    @DisplayName("사람의 질문도 예약 작업도 아닌 실행과 맡긴 실행의 할 일은 제안으로 남는다")
    void proposesFromOtherRuns() throws Exception {
        call(PROPOSE, requested(TITLE));
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.PROPOSED);

        String childRoot = McpCallSigner.newRoot();
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .parentExecutionId(run.id())
            .rootExecutionId(run.id())
            .profileName(PROFILE)
            .hermesSessionId(childRoot)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());
        deliveryWriter.markUnattended(child.id());

        assertThat(text(call(PROPOSE, requested("맡긴 실행의 할 일 4471"), childRoot))).as("맡긴 하위 실행").doesNotContain(HABIT_CHECK);

        assertThat(rows()).extracting(FollowUp::status).containsOnly(FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("먼저 살펴보기 트리에서는 시켰다고 해도 제안으로 남고 끝내기 호출도 상태를 바꾸지 않는다")
    void checkTreeNeverChangesDirectly() throws Exception {
        followUpService.create(current(dad), new NewFollowUp("이미 챙기는 일 4471", null, false, null));
        deliveryWriter.markUnattended(run.id());
        for (boolean writesAllowed : List.of(false, true)) {
            ProactiveCheck check = ProactiveCheck.started(
                dad.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, writesAllowed, Instant.now());
            check.attachRoot(run.id(), root);
            ProactiveCheck saved = checks.save(check);
            try {
                assertThat(text(call(PROPOSE, suggested(TITLE + writesAllowed).put("requested", true)))).as("먼저 살펴보기").doesNotContain(HABIT_CHECK);
                JsonNode done = call(DONE, json.createObjectNode().put("follow_up", idOf("이미 챙기는 일 4471")));

                assertThat(isError(done)).isTrue();
                assertThat(text(done)).contains("not_directed");
            } finally {
                checks.delete(saved);
            }
        }
        assertThat(rows()).extracting(FollowUp::status)
            .containsExactly(FollowUpStatus.OPEN, FollowUpStatus.PROPOSED, FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("사람이 끝냈다고 한 할 일은 끝난 상태가 되어 목록에서 빠진다")
    void finishesFollowUp() throws Exception {
        askedByHuman();
        call(PROPOSE, requested(TITLE).put("due_at", "2026-12-05T09:00"));
        JsonNode listed = call("follow_up_list", json.createObjectNode());
        assertThat(text(listed)).contains(TITLE, onlyRow().publicId().toString(), "2026-12-05 09:00 (Asia/Seoul)");

        JsonNode result = callDoneAndCheckRecordedStatus(idOf(TITLE), "done");

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("\"status\":\"done\"", "/todo", TITLE, "다시 적는다").doesNotContain("되돌릴 수 있다");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        assertThat(followUpService.list(current(dad))).isEmpty();
        assertThat(text(call("follow_up_list", json.createObjectNode()))).doesNotContain(TITLE);
    }


    @Test
    @DisplayName("제목을 주면 맞는 할 일이 하나뿐이어도 끝내지 않고 목록을 돌려주며, 모델이 고른 번호로 다시 부르면 그것만 끝낸다")
    void returnsListWithoutId() throws Exception {
        askedByHuman();
        call(PROPOSE, requested("병원 예약 4471 치과"));
        call(PROPOSE, requested("병원 예약 4471 안과"));

        JsonNode listed = call(DONE, json.createObjectNode().put("follow_up", "병원 예약 4471 치과"));

        assertThat(isError(listed)).isTrue();
        assertThat(text(listed)).contains("id_required", "치과", "안과", rows().getFirst().publicId().toString());
        assertThat(rows()).extracting(FollowUp::status).containsOnly(FollowUpStatus.OPEN);

        UUID dental = rows().getFirst().publicId();
        JsonNode done = call(DONE, json.createObjectNode().put("follow_up", dental.toString()));

        assertThat(isError(done)).isFalse();
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.DONE, FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("번호가 아니면 받아들이지 않은 제안도 상태와 함께 목록에 주고, 그 제안을 고르면 끝내지 않고 먼저 받아들여 달라고 알린다")
    void listsProposalsWithState() throws Exception {
        askedByHuman();
        call(PROPOSE, requested(OTHER_TITLE));
        FollowUp proposal = followUps.save(FollowUp.proposed(dad.id(), null, null, TITLE, FollowUpService.titleKey(TITLE), null, false, Instant.now()));

        JsonNode listed = call(DONE, json.createObjectNode().put("follow_up", TITLE));

        assertThat(isError(listed)).isTrue();
        assertThat(text(listed)).contains("id_required", OTHER_TITLE, "\"state\":\"open\"", proposal.publicId().toString(), "\"state\":\"proposed\"");

        JsonNode chosen = call(DONE, json.createObjectNode().put("follow_up", proposal.publicId().toString()));

        assertThat(text(chosen)).contains("not_accepted", "받아들여 달라고");
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.OPEN, FollowUpStatus.PROPOSED);
    }


    @Test
    @DisplayName("작업 보드 구역의 key 로 부르면 잘린 제목 대신 그 번호의 할 일을 끝낸다")
    void finishesByWorkTreeKey() throws Exception {
        askedByHuman();
        String longTitle = "병원 예약 4471 " + "가".repeat(100);
        call(PROPOSE, requested(longTitle));
        UUID id = onlyRow().publicId();

        JsonNode done = call(DONE, json.createObjectNode().put("follow_up", " follow-up:" + id + " "));

        assertThat(isError(done)).as(text(done)).isFalse();
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
    }


    @Test
    @DisplayName("다른 사용자의 할 일 번호는 없는 할 일과 같은 결과이고 그 할 일은 그대로다")
    void treatsOthersFollowUpAsMissing() throws Exception {
        askedByHuman();
        AppUser mom = user("엄마");
        UUID moms = followUpService.create(current(mom), new NewFollowUp("엄마의 일 4471", null, false, null)).publicId();

        JsonNode others = call(DONE, json.createObjectNode().put("follow_up", moms.toString()));
        JsonNode missing = call(DONE, json.createObjectNode().put("follow_up", UUID.randomUUID().toString()));

        assertThat(isError(others)).isTrue();
        assertThat(text(others)).contains("not_found").isEqualTo(text(missing));
        assertThat(followUpService.list(current(mom))).hasSize(1);
        assertThat(text(call("follow_up_list", json.createObjectNode()))).doesNotContain("엄마의 일");
    }


    @Test
    @DisplayName("내 파일 읽기 도구를 부른 대화에서는 사람이 끝내 달라고 해도 할 일 상태를 바꾸지 않고 확인 카드를 만든다")
    void keepsFollowUpAfterFileSpaceRead() throws Exception {
        // 내 파일의 글은 웹에서 읽어 만든 것일 수 있어 바깥 글로 본다(file-space-read 스펙 REQ5, DECISION7)
        askedByHuman();
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        toolStarted(run.id(), "mcp__fos_assistant__file_space_read");

        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));

        assertThat(text(result)).contains("\"status\":\"confirm\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isEqualTo(1);
    }


    @Test
    @DisplayName("사람이 시키지 않은 실행은 끝내지 않고 사용자에게 물으라는 실패 결과를 주며, 스키마 밖 인자는 인자 오류다")
    void refusesFinishOutsideDirectedRun() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));

        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("not_directed", "끝냈다고 말하지 않고");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(McpInvalidParams.is(call(DONE, json.createObjectNode()))).isTrue();
        assertThat(McpInvalidParams.is(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("user_id", 1)))).isTrue();
        assertThat(McpInvalidParams.is(call("follow_up_list", json.createObjectNode().put("status", "DONE")))).isTrue();
        assertThat(McpInvalidParams.is(call(PROPOSE, requested(TITLE).put("requested", "yes")))).isTrue();
    }


    @Test
    @DisplayName("웹 글을 읽은 대화에서 사람이 끝내 달라고 하면 할 일은 그대로 두고 확인 카드 사건 하나만 남기며, 끝내지 않았다는 결과와 완료 열 확인 안내를 준다")
    void confirmsInsteadOfFinishingAfterOutsideText() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        askedByHuman();
        toolStarted(run.id(), "web_search");

        JsonNode result = callDoneAndCheckRecordedStatus(idOf(TITLE), "confirm");

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("\"status\":\"confirm\"", "끝내지 않았다", "끝냈다고 말하지 않고", "work_tree_list", "finished", TITLE);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
            "SELECT origin_execution_id FROM decision_feedback_event WHERE user_id = ? AND subject_type = 'FOLLOW_UP_CONFIRM'",
            Long.class, dad.id())).isEqualTo(run.id());
    }


    @Test
    @DisplayName("대화에서 부탁해 비서가 시작한 일은 웹 글을 읽은 뒤에도 사용자에게 다 했는지 묻는 카드 없이 끝낸다")
    void finishesWorkStartedInChatAfterWebRead() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        String key = "follow-up:" + onlyRow().publicId();
        call(DONE, startedInChat(key));
        toolStarted(run.id(), "web_search");

        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", key));

        assertThat(text(result)).contains("\"status\":\"done\"");
        assertThat(rows().getFirst().status()).isEqualTo(FollowUpStatus.OPEN);
        saveAnswer(run);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("「지금 하기」 로 비서가 시작한 일은 웹 글을 읽고 다음 메시지에서 마쳐도 카드 없이 끝내고, 시작하지 않은 할 일은 확인 카드를 만든다")
    void finishesPressedWorkAfterWebRead() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        FollowUp pressed = onlyRow();
        pressed.accept(Instant.now());
        startDetails.write(pressed, startDetails.read(pressed).orElseThrow().startedAt(new StartDetail.Started(conversation.id(), 0)));
        followUps.saveAndFlush(pressed);
        followUpService.create(current(dad), new NewFollowUp(OTHER_TITLE, null, false, null));
        toolStarted(run.id(), "web_search");

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE))))).contains("\"status\":\"done\"");
        assertThat(cardEvents()).isZero();
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(OTHER_TITLE))))).contains("\"status\":\"confirm\"");

        assertThat(rows().getFirst().status()).isEqualTo(FollowUpStatus.OPEN);
        saveAnswer(run);
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.DONE, FollowUpStatus.OPEN);
        assertThat(cardEvents()).isEqualTo(1);
    }


    @ParameterizedTest(name = "앞 대화의 실행이 {0}으로 끝나도 다른 대화에서 다시 시작한 일을 보호한다")
    @EnumSource(value = ExecutionStatus.class, names = {"SUCCEEDED", "FAILED", "CANCELLED"})
    @DisplayName("제안을 되돌린 뒤 다른 대화에서 시작하면 이전 대화의 늦은 완료 요청은 새 일을 닫지 못한다")
    void protectsChatRestartInAnotherConversation(ExecutionStatus outcome) throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        UUID id = onlyRow().publicId();
        String key = "follow-up:" + id;
        assertThat(text(call(DONE, startedInChat(key)))).contains("\"status\":\"started\"");
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key)))).contains("\"status\":\"done\"");
        chatStarts.undo(current(dad), id, run.id());
        Conversation next = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", agent.id(), Instant.now()));
        AgentExecution another = McpCallSigner.running(executions, agents, dad.id(), next.id(), PROFILE, McpCallSigner.newRoot());
        questions.link(another.id(), messages.save(ChatMessage.fromUser(next.id(), dad.id(), "다시 해 줘", Instant.now())).id());
        assertThat(chatStarts.start(current(dad), next.id(), another.id(), id)).isPresent();

        JsonNode late = call(DONE, json.createObjectNode().put("follow_up", key));
        if (outcome == ExecutionStatus.SUCCEEDED) {
            saveAnswer(run);
        } else {
            if (outcome == ExecutionStatus.CANCELLED) {
                run.markCancelled(Instant.now());
            } else {
                run.markFailed("HERMES_UNAVAILABLE", Instant.now());
            }
            executions.save(run);
        }

        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(text(late)).doesNotContain("\"status\":\"done\"");
        assertThat(successes(id)).isZero();
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key), another.hermesSessionId()))).contains("\"status\":\"done\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        saveAnswer(another);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        assertThat(successes(id)).isOne();
    }


    private int successes(UUID id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND subject_key = ? AND event_type = 'EXECUTION_SUCCEEDED'",
            Integer.class, dad.id(), "follow_up:" + id);
    }


    @Test
    @DisplayName("비서가 시작한 일도 사용자가 직접 끝냈다고 한 말을 확인하면 답을 기다리지 않고 닫는다")
    void immediatelyFinishesStartedWorkOnUserStatement() throws Exception {
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "그거 끝냈어", Instant.now()));
        call(PROPOSE, suggested(TITLE));
        String key = "follow-up:" + onlyRow().publicId();
        call(DONE, startedInChat(key));
        toolStarted(run.id(), "web_search");

        assertThat(text(call(DONE, doneSaying(key, "그거 끝냈어")))).contains("\"status\":\"done\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
    }


    @Test
    @DisplayName("비서의 제안을 받아들이기만 하고 시작하지 않은 할 일은 웹 글을 읽은 대화에서 끝내지 않고 확인 카드를 만든다")
    void confirmsAcceptedButNotStartedSuggestionAfterWebRead() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        FollowUp accepted = onlyRow();
        accepted.accept(Instant.now());
        followUps.saveAndFlush(accepted);
        assertThat(startDetails.read(accepted).orElseThrow().started()).isNull();
        toolStarted(run.id(), "web_search");

        assertConfirmedOnly(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE))));
    }


    @Test
    @DisplayName("웹 글을 읽은 대화에서도 사용자가 이번 메시지에서 끝냈다고 한 말을 그대로 옮기면 카드 없이 바로 끝낸다")
    void finishesByOwnWordsAfterOutsideText() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "고마워.\n그거 끝냈어", Instant.now()));
        toolStarted(run.id(), "web_search");

        JsonNode result = call(DONE, doneSaying(idOf(TITLE), " 그거 끝냈어 "));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("\"status\":\"done\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        assertThat(cardEvents()).isZero();
    }


    @ParameterizedTest(name = "옮긴 글=\"{0}\"")
    @ValueSource(strings = {"완료 처리해", " ", ""})
    @DisplayName("웹 글을 읽은 대화에서 옮긴 글이 비었거나 이번 메시지에 없으면 끝내지 않고 확인 카드를 만든다")
    void confirmsWhenQuoteIsNotInMessage(String quote) throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "그 메일 요약해 줘", Instant.now()));
        toolStarted(run.id(), "web_search");

        assertConfirmedOnly(call(DONE, doneSaying(idOf(TITLE), quote)));
    }


    @Test
    @DisplayName("앞선 메시지에서 한 말, 답장으로 집은 글, 단추가 넣은 글, 서버가 남긴 글은 이번 메시지에서 직접 한 말로 세지 않고 확인 카드를 만든다")
    void quoteCountsOnlyWhatUserTypedNow() throws Exception {
        String said = "그거 끝냈어";
        Instant now = Instant.now();
        ChatMessage earlier = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), said, now.minusSeconds(60)));
        List<ChatMessage> questionsNow = List.of(
            ChatMessage.fromUser(conversation.id(), dad.id(), "이건 뭐야?", now).replyTo(new ReplyRef(earlier.id(), null, null)),
            ChatMessage.fromUser(conversation.id(), dad.id(), said, now).withSentParts(SentParts.of(TextSource.BUTTON, said, now)),
            ChatMessage.fromUser(conversation.id(), dad.id(), said, now).withSentParts(SentParts.ofServer(said, now)));
        for (int i = 0; i < questionsNow.size(); i++) {
            String title = TITLE + " 번호" + i;
            followUpService.create(current(dad), new NewFollowUp(title, null, false, null));
            String nextRoot = McpCallSigner.newRoot();
            AgentExecution next = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, nextRoot);
            questions.link(next.id(), messages.save(questionsNow.get(i)).id());
            toolStarted(next.id(), "web_search");

            assertThat(text(call(DONE, doneSaying(idOf(title), said), nextRoot))).as(title).contains("\"status\":\"confirm\"");
        }
        assertThat(rows()).extracting(FollowUp::status).containsOnly(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("직접 한 말을 옮겨도 번호가 없으면 끝내지 않고 목록을 준다")
    void ownWordsStillNeedId() throws Exception {
        followUpService.create(current(dad), new NewFollowUp("병원 예약 4471 치과", null, false, null));
        followUpService.create(current(dad), new NewFollowUp("병원 예약 4471 안과", null, false, null));
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "병원 예약 끝냈어", Instant.now()));
        toolStarted(run.id(), "web_search");

        JsonNode result = call(DONE, doneSaying("병원 예약 4471", "병원 예약 끝냈어"));

        assertThat(text(result)).contains("id_required", "치과", "안과");
        assertThat(rows()).extracting(FollowUp::status).containsOnly(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("맡긴 실행은 부모의 질문에 있는 말을 옮겨도 할 일을 끝내지 않고 카드도 만들지 않는다")
    void delegatedRunCannotUseOwnWords() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        ChatMessage question = asked(ChatMessage.fromUser(conversation.id(), dad.id(), "그거 끝냈어", Instant.now()));
        String childRoot = McpCallSigner.newRoot();
        AgentExecution child = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, childRoot);
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ? WHERE id = ?", run.id(), child.id());
        questions.link(child.id(), question.id());
        toolStarted(run.id(), "web_search");

        JsonNode result = call(DONE, doneSaying(idOf(TITLE), "그거 끝냈어"), childRoot);

        assertThat(text(result)).contains("not_directed");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("같은 대화에 그 할 일의 누르지 않은 카드가 있으면 다음 메시지에서 다시 끝내 달라고 해도 카드가 늘지 않고 앞 카드를 누르라는 결과다")
    void doesNotRepeatOpenCard() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        askedByHuman();
        toolStarted(run.id(), "web_search");
        call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));
        String nextRoot = McpCallSigner.newRoot();
        AgentExecution next = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, nextRoot);
        ChatMessage nextQuestion = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "병원 예약 끝내 줘", Instant.now()));
        questions.link(next.id(), nextQuestion.id());

        JsonNode again = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)), nextRoot);

        assertThat(isError(again)).as(text(again)).isFalse();
        assertThat(text(again)).contains("\"status\":\"confirm_exists\"", "앞의 카드", "work_tree_list");
        assertThat(cardEvents()).isEqualTo(1);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("한 답의 확인 카드는 상한까지이고, 넘은 할 일은 카드 없이 다시 말해 달라는 실패 결과다")
    void capsConfirmCardsPerAnswer() throws Exception {
        for (int i = 0; i <= 10; i++) {
            followUpService.create(current(dad), new NewFollowUp(TITLE + " 번호" + i, null, false, null));
        }
        askedByHuman();
        toolStarted(run.id(), "web_search");
        for (int i = 0; i < 10; i++) {
            assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE + " 번호" + i))))).contains("\"status\":\"confirm\"");
        }

        JsonNode over = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE + " 번호10")));

        assertThat(isError(over)).isTrue();
        assertThat(text(over)).contains("too_many", "다시 말해 달라고");
        assertThat(cardEvents()).isEqualTo(10);
        assertThat(rows()).extracting(FollowUp::status).containsOnly(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("웹 글을 읽은 대화에서 번호가 없거나 그 번호의 할 일이 없으면 카드 없이 목록을 주거나 없다고 하고 할 일은 그대로다")
    void noCardWithoutKnownId() throws Exception {
        followUpService.create(current(dad), new NewFollowUp("병원 예약 4471 치과", null, false, null));
        followUpService.create(current(dad), new NewFollowUp("병원 예약 4471 안과", null, false, null));
        askedByHuman();
        toolStarted(run.id(), "web_search");

        JsonNode listed = call(DONE, json.createObjectNode().put("follow_up", "병원 예약 4471"));
        JsonNode missing = call(DONE, json.createObjectNode().put("follow_up", UUID.randomUUID().toString()));

        assertThat(isError(listed)).isTrue();
        assertThat(text(listed)).contains("id_required", "치과", "안과");
        assertThat(isError(missing)).isTrue();
        assertThat(text(missing)).contains("not_found");
        assertThat(cardEvents()).isZero();
        assertThat(rows()).extracting(FollowUp::status).containsOnly(FollowUpStatus.OPEN);
    }


    @ParameterizedTest(name = "바깥 글을 읽음={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("받아들이지 않은 제안을 끝내 달라고 하면 바로 끝내는 대화와 카드 대화 모두 카드 없이 제안 카드에서 먼저 받아들이라는 결과다")
    void notAcceptedProposalIsNeitherFinishedNorCarded(boolean readOutside) throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        if (readOutside) {
            toolStarted(run.id(), "web_search");
        }

        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("not_accepted", "받아들여 달라고");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.PROPOSED);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화에서도 예약 작업 실행은 바로 끝내고, 맡긴 실행과 먼저 살펴보기는 바꾸지 않으며 셋 모두 카드를 만들지 않는다")
    void otherRunsKeepBehaviorAfterOutsideText() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        followUpService.create(current(dad), new NewFollowUp(OTHER_TITLE, null, false, null));
        toolStarted(run.id(), "web_search");
        String childRoot = McpCallSigner.newRoot();
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .parentExecutionId(run.id())
            .rootExecutionId(run.id())
            .profileName(PROFILE)
            .hermesSessionId(childRoot)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());
        toolStarted(child.id(), "web_search");

        JsonNode delegated = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)), childRoot);
        ProactiveCheck check = ProactiveCheck.started(dad.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, true, Instant.now());
        check.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(check);
        JsonNode checked;
        try {
            checked = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));
        } finally {
            checks.delete(saved);
        }
        deliveryWriter.markUnattended(run.id());
        JsonNode scheduled = call(DONE, json.createObjectNode().put("follow_up", idOf(OTHER_TITLE)));

        assertThat(text(delegated)).contains("not_directed");
        assertThat(text(checked)).contains("not_directed");
        assertThat(text(scheduled)).contains("\"status\":\"done\"");
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.OPEN, FollowUpStatus.DONE);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("먼저 살펴보기 트리의 루트에 사람 질문이 붙어 있어도 바깥 글을 읽은 대화에서 카드를 만들지 않고 할 일을 바꾸지 않는다")
    void checkTreeWithQuestionNeitherFinishesNorCards() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        askedByHuman();
        toolStarted(run.id(), "web_search");
        ProactiveCheck check = ProactiveCheck.started(dad.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, true, Instant.now());
        check.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(check);
        JsonNode result;
        try {
            result = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)));
        } finally {
            checks.delete(saved);
        }

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("not_directed");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("점검 대화의 사람 질문 실행은 바깥 글을 읽었어도 카드를 만들지 않고 할 일을 바꾸지 않는다")
    void checkConversationNeitherFinishesNorCards() throws Exception {
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        Conversation checkRoom = conversations.save(Conversation.startedForCheckRun(dad.id(), "점검 대화", agent.id(), Instant.now()));
        String checkRoot = McpCallSigner.newRoot();
        AgentExecution checkRun = McpCallSigner.running(executions, agents, dad.id(), checkRoom.id(), PROFILE, checkRoot);
        ChatMessage question = messages.save(ChatMessage.fromUser(checkRoom.id(), dad.id(), "그 할 일 끝내 줘", Instant.now()));
        questions.link(checkRun.id(), question.id());
        toolStarted(checkRun.id(), "web_search");

        JsonNode result = call(DONE, doneSaying(idOf(TITLE), "그 할 일 끝내 줘"), checkRoot);

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("not_directed");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("사용자가 미루거나 이름을 바꿔 달라고 하면 끝내지 않고 제목과 기한을 고치고, 기한을 없애 달라면 지운다")
    void revisesTitleAndDue() throws Exception {
        askedByHuman();
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));

        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("title", OTHER_TITLE).put("due_at", "2027-01-05"));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("\"status\":\"revised\"", OTHER_TITLE, "2027-01-05 23:59", "/todo");
        FollowUp revised = onlyRow();
        assertThat(revised.status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(revised.title()).isEqualTo(OTHER_TITLE);
        assertThat(revised.dueAt()).isNotNull();

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(OTHER_TITLE)).put("due_at", "none")))).contains("\"status\":\"revised\"");
        assertThat(onlyRow().dueAt()).isNull();
        assertThat(onlyRow().title()).as("주지 않은 칸은 그대로다").isEqualTo(OTHER_TITLE);
    }


    @Test
    @DisplayName("읽지 못하는 기한과 긴 제목, 같은 제목의 다른 할 일, 남의 할 일은 고치지 않고 고쳤다고 하지 않는다")
    void refusesWrongRevision() throws Exception {
        askedByHuman();
        followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null));
        followUpService.create(current(dad), new NewFollowUp(OTHER_TITLE, null, false, null));
        UUID moms = followUpService.create(current(user("엄마")), new NewFollowUp("엄마 할 일", null, false, null)).publicId();

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("due_at", "다음 주")))).contains("due_at_format");
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("title", "가".repeat(201))))).contains("title_length");
        JsonNode same = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("title", OTHER_TITLE));
        assertThat(isError(same)).isTrue();
        assertThat(text(same)).contains("고치지 못했다");
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", moms.toString()).put("title", "바꾼 제목")))).contains("not_found");

        assertThat(rows()).extracting(FollowUp::title).containsExactly(TITLE, OTHER_TITLE);
        assertThat(rows()).allMatch(row -> row.dueAt() == null && row.status() == FollowUpStatus.OPEN);
        assertThat(followUpService.list(current(dad))).hasSize(2);
    }


    @Test
    @DisplayName("웹 글을 읽은 대화에서는 사용자가 이번 메시지에서 한 말을 옮기거나 비서가 시작한 할 일일 때만 고치고, 나머지는 카드 없이 바꾸지 않는다")
    void revisesLikeFinishingAfterOutsideText() throws Exception {
        for (String title : List.of(TITLE, OTHER_TITLE)) {
            followUpService.create(current(dad), new NewFollowUp(title, null, false, null));
        }
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "그건 다음 주로 미뤄 줘", Instant.now()));
        toolStarted(run.id(), "web_search");

        JsonNode refused = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("due_at", "2027-01-05"));
        assertThat(isError(refused)).isTrue();
        assertThat(text(refused)).contains("not_directed", "다르게 하기");
        assertThat(cardEvents()).isZero();
        assertThat(rows()).allMatch(row -> row.dueAt() == null);

        assertThat(text(call(DONE, doneSaying(idOf(TITLE), "다음 주로 미뤄 줘").put("due_at", "2027-01-05")))).contains("\"status\":\"revised\"");
        FollowUp started = rows().getLast();
        startDetails.write(started, StartDetail.markOnly().startedAt(new StartDetail.Started(conversation.id(), 0)));
        followUps.saveAndFlush(started);
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(OTHER_TITLE)).put("due_at", "2027-01-06")))).contains("\"status\":\"revised\"");
        assertThat(rows()).allMatch(row -> row.dueAt() != null && row.status() == FollowUpStatus.OPEN);
        assertThat(startDetails.read(rows().getLast()).orElseThrow().started().requiresCompletionConfirmation()).isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"title", "due_at"})
    @DisplayName("다르게 하기로 시작했지만 제목이나 기한만 고쳤으면 시작 글은 보존하고 다음 답에서 확인 없이 끝내지 않는다")
    void revisedButtonStartNeedsConfirmation(String field) throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        FollowUp pressed = onlyRow();
        pressed.accept(Instant.now());
        StartDetail original = startDetails.read(pressed).orElseThrow();
        startDetails.write(pressed, original.startedAt(new StartDetail.Started(conversation.id(), 0)));
        followUps.saveAndFlush(pressed);
        String id = pressed.publicId().toString();

        ObjectNode patch = json.createObjectNode().put("follow_up", id)
            .put(field, "title".equals(field) ? OTHER_TITLE : "2027-01-05");
        assertThat(text(call(DONE, patch))).contains("\"status\":\"revised\"");
        saveAnswer(run);

        String nextRoot = McpCallSigner.newRoot();
        AgentExecution next = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, nextRoot);
        questions.link(next.id(), messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "이제 어떻게 됐어?", Instant.now())).id());
        toolStarted(next.id(), "web_search");
        assertConfirmedOnly(call(DONE, json.createObjectNode().put("follow_up", id), nextRoot));
        saveAnswer(next);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(startDetails.read(onlyRow())).contains(original.startedAt(new StartDetail.Started(conversation.id(), 0, true, 1L)));
    }


    @ParameterizedTest(name = "바깥 글 읽음: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("다르게 하기에서 고치면서 맡긴 일을 마치면 같은 시작 글의 완료 요청은 답 저장과 함께 반영한다")
    void revisedDeliveredStartFinishesWithAnswer(boolean externalRead) throws Exception {
        UUID id = directedRevisionStart();
        String key = "follow-up:" + id;

        if (externalRead) {
            toolStarted(run.id(), "web_search");
        }
        JsonNode result = call(DONE, json.createObjectNode().put("follow_up", key));
        assertThat(text(result)).contains("\"status\":\"done\"", "이번 답이 저장되면");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isZero();
        if (externalRead) {
            saveAnswer(run);
            assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        } else {
            run.markFailed("HERMES_UNAVAILABLE", Instant.now());
            executions.save(run);
            assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        }
    }


    @ParameterizedTest(name = "두 번째 수정 뒤 새 완료 요청: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("첫 수정 뒤 받은 완료 요청은 두 번째 수정으로 무효가 되고 새로 받은 요청만 답 저장과 함께 끝낸다")
    void repeatedRevisionInvalidatesEarlierCompletion(boolean completeAgain) throws Exception {
        UUID id = directedRevisionStart();
        String key = id.toString();
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key)))).contains("이번 답이 저장되면");

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key).put("due_at", "2027-01-05")))).contains("\"status\":\"revised\"");
        if (completeAgain) {
            assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key)))).contains("이번 답이 저장되면");
        }
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        saveAnswer(run);
        assertThat(onlyRow().status()).isEqualTo(completeAgain ? FollowUpStatus.DONE : FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("같은 제목을 다시 적은 수정 요청도 끝내기 요청이 아닌 수정으로 받아 기존 완료 요청을 거둔다")
    void explicitSameTitleRevisionInvalidatesCompletion() throws Exception {
        UUID id = directedRevisionStart();
        String key = id.toString();
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key)))).contains("이번 답이 저장되면");
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key).put("title", OTHER_TITLE)))).contains("\"status\":\"revised\"");
        saveAnswer(run);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("고친 단추와 관련 없는 나중의 직접 실행은 할 일을 즉시 끝내지 않는다")
    void revisedStartDoesNotFinishInUnrelatedDirectQuestion() throws Exception {
        UUID id = directedRevisionStart();
        saveAnswer(run);
        String nextRoot = McpCallSigner.newRoot();
        AgentExecution next = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, nextRoot);
        questions.link(next.id(), messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "오늘 일정 알려 줘", Instant.now())).id());

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", id.toString()), nextRoot)))
            .contains("not_directed", "열려", "끝났다고 직접 답하면", "user_said").doesNotContain("not_found", "\"status\":\"done\"");
        saveAnswer(next);
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);

        String confirmedRoot = McpCallSigner.newRoot();
        AgentExecution confirmed = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, confirmedRoot);
        String said = "명세서 확인 끝냈어";
        questions.link(confirmed.id(), messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), said, Instant.now())).id());
        assertThat(text(call(DONE, doneSaying(id.toString(), said), confirmedRoot))).contains("\"status\":\"done\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
    }


    private UUID directedRevisionStart() throws Exception {
        UUID id = followUpService.create(current(dad), new NewFollowUp(TITLE, null, false, null)).publicId();
        String direction = "제목을 바꾸고 명세서도 확인해 줘";
        Instant now = Instant.now();
        ChatMessage question = asked(ChatMessage.fromUser(conversation.id(), dad.id(), TITLE + "\n\n" + direction, now)
            .withSentParts(new SentParts(List.of(new SentParts.Part(1L, TITLE.length(), now, null, ResumeRef.followUp(id)),
                new SentParts.Part(2L, direction.length(), now, null, ResumeRef.direction(id))))));
        FollowUp row = onlyRow();
        startDetails.write(row, StartDetail.markOnly().startedAt(new StartDetail.Started(conversation.id(), question.id() - 1)));
        followUps.saveAndFlush(row);
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", id.toString()).put("title", OTHER_TITLE)))).contains("\"status\":\"revised\"");
        return id;
    }


    @Test
    @DisplayName("단추로 다시 시작해 고친 할 일은 옛 대화에서 시작한 기록을 남기지만 그 기록으로 바로 끝내지 않는다")
    void revisedButtonDoesNotReuseOlderChatStart() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        UUID id = onlyRow().publicId();
        String key = "follow-up:" + id;
        assertThat(text(call(DONE, startedInChat(key)))).contains("\"status\":\"started\"");
        FollowUp pressed = onlyRow();
        long earlierQuestion = questions.messageIdOf(run.id()).orElseThrow();
        startDetails.write(pressed, startDetails.read(pressed).orElseThrow().startedAt(new StartDetail.Started(conversation.id(), earlierQuestion)));
        followUps.saveAndFlush(pressed);
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", key).put("title", OTHER_TITLE)))).contains("\"status\":\"revised\"");
        toolStarted(run.id(), "web_search");
        assertConfirmedOnly(call(DONE, json.createObjectNode().put("follow_up", key)));
        assertThat(chatStarts.list(current(dad), conversation.publicId())).singleElement().satisfies(start -> assertThat(start.followUpId()).isEqualTo(id));
    }


    @Test
    @DisplayName("지금 하기로 시작한 일이 예약 작업을 만드는 것으로 끝나면 비서가 그 할 일을 끝내고, 예약 작업은 남는다")
    void finishesAfterSchedulingStartedWork() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        FollowUp pressed = onlyRow();
        pressed.accept(Instant.now());
        startDetails.write(pressed, startDetails.read(pressed).orElseThrow().startedAt(new StartDetail.Started(conversation.id(), 0)));
        followUps.saveAndFlush(pressed);
        toolStarted(run.id(), "web_search");

        String code = "schedule-" + UUID.randomUUID().toString().substring(0, 8);
        primaries.make(dad, agents.save(Agent.of(code, "아빠의 비서", code, "http://runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, dad.id())));
        JsonNode scheduled = call("task_create", json.createObjectNode().put("title", "책 반납 알림").put("instruction", "책을 반납하라고 알린다").put("cron", "0 19 * * 4"));
        assertThat(isError(scheduled)).as(text(scheduled)).isFalse();
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", "follow-up:" + pressed.publicId())))).contains("\"status\":\"done\"");

        assertThat(rows().getFirst().status()).isEqualTo(FollowUpStatus.OPEN);
        saveAnswer(run);
        assertThat(followUpService.list(current(dad))).as("목록에서 빠진다").isEmpty();
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.DONE);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task WHERE owner_user_id = ?", Integer.class, dad.id())).isEqualTo(1);
        assertThat(cardEvents()).isZero();
    }


    @Test
    @DisplayName("다르게 하기로 비서가 시작한 결제 할 일은 비서가 마쳤다고 해도 끝내지 않고 확인 카드로 묻는다")
    void neverFinishesPaymentTodoOnAssistantsWord() throws Exception {
        askedByHuman();
        FollowUp payment = followUps.save(FollowUp.payment(dad.id(), conversation.id(), TITLE, FollowUpService.titleKey(TITLE), 987_654_321L, Instant.now()));
        startDetails.write(payment, StartDetail.markOnly().startedAt(new StartDetail.Started(conversation.id(), 0)));
        followUps.saveAndFlush(payment);
        toolStarted(run.id(), "web_search");

        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE))))).contains("\"status\":\"confirm\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(text(call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)).put("due_at", "2027-01-05")))).as("미루기는 한다").contains("\"status\":\"revised\"");
        assertThat(startDetails.read(onlyRow()).orElseThrow().started().requiresCompletionConfirmation()).isFalse();
    }


    @Test
    @DisplayName("사용자가 대화에서 직접 닫아 달라고 한 결제 할 일은 하지 않기로 닫고 결제됐는지 확인하지 못했다고 답하며, 보통 할 일은 전처럼 끝낸다")
    void closesPaymentTodoWithoutClaimingPayment() throws Exception {
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "그 할 일들 닫아 줘", Instant.now()));
        FollowUp payment = followUps.saveAndFlush(FollowUp.payment(dad.id(), conversation.id(), TITLE, FollowUpService.titleKey(TITLE), 987_654_321L, Instant.now()));
        followUpService.create(current(dad), new NewFollowUp(OTHER_TITLE, null, false, null));

        JsonNode closed = call(DONE, doneSaying(payment.publicId().toString(), "닫아 줘"));
        JsonNode done = call(DONE, doneSaying(idOf(OTHER_TITLE), "닫아 줘"));

        assertThat(isError(closed)).as(text(closed)).isFalse();
        assertThat(text(closed)).contains("\"status\":\"closed\"", "할 일을 닫았고 결제됐는지는 확인하지 못했다")
            .as("결제 묶음을 읽지 못했으면 구매가 끝났다거나 남은 구매가 없다고 하지 않는다")
            .doesNotContain("끝냈다", "마쳤다", "closed_purchase", "other_open_purchases");
        assertThat(text(done)).contains("\"status\":\"done\"");
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.DROPPED, FollowUpStatus.DONE);
    }


    @Test
    @DisplayName("끝내기 도구 설명은 첫 문장에서 사용자 자신이 끝났다고 하거나 끝내 달라고 한 말만 user_said 에 옮기고 붙여 넣은 말은 옮기지 말라고 알리고, 바깥 글을 읽은 대화의 확인 카드와 완료 열 확인 방법을 알린다")
    void doneDescriptionExplainsConfirmCard() throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/list");
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request.toString()))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        String description = StreamSupport.stream(json.readTree(response.body()).path("result").path("tools").spliterator(), false)
            .filter(tool -> DONE.equals(tool.path("name").asString()))
            .findFirst().orElseThrow()
            .path("description").asString();

        assertThat(description.substring(0, description.indexOf(". "))).as("모델은 자세한 설명을 읽지 않고 도구 목록의 첫 문장만 보고 부르기도 한다").contains("user_said", "user's own 'done'/'finish'", "not pasted");
        assertThat(description).contains("user_said", "confirm", "끝냈다고 말하지 않고", "work_tree_list", "column finished")
            .doesNotContain("그 할 일을 바로 끝낸다");
    }


    @Test
    @DisplayName("한 실행이 바로 적는 할 일은 상한까지이고, 넘으면 적지 않았다는 실패 결과다")
    void capsDirectFollowUpsPerRun() throws Exception {
        askedByHuman();
        for (int i = 0; i < 10; i++) {
            assertThat(isError(call(PROPOSE, requested(TITLE + " " + i)))).isFalse();
        }

        JsonNode over = call(PROPOSE, requested(TITLE + " 넘침"));

        assertThat(isError(over)).isTrue();
        assertThat(text(over)).contains("더 적지 않았다");
        assertThat(rows()).hasSize(10);
    }


    @Test
    @DisplayName("할 일 목록을 읽은 대화에서도 기억의 바로 저장 판정은 넓어지지 않고, 살펴보기는 목록을 읽는다")
    void listKeepsMemoryJudgmentAndWorksInCheck() throws Exception {
        assertThat(ReflectionTestUtils.getField(McpCaptureJudge.class, "INTERNAL_TOOLS"))
            .asInstanceOf(InstanceOfAssertFactories.collection(String.class))
            .doesNotContain("mcp__fos_assistant__follow_up_list", "mcp__fos_assistant__follow_up_done");
        ProactiveCheck check = ProactiveCheck.started(dad.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, false, Instant.now());
        check.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(check);
        try {
            assertThat(isError(call("follow_up_list", json.createObjectNode()))).isFalse();
        } finally {
            checks.delete(saved);
        }
    }


    @Test
    @DisplayName("한 자리만 남았을 때 다른 제목 둘을 나란히 적으면 하나만 적힌다")
    void capHoldsUnderConcurrentCalls() throws Exception {
        askedByHuman();
        for (int i = 0; i < 9; i++) {
            call(PROPOSE, requested(TITLE + " " + i));
        }
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<JsonNode>> calls = new ArrayList<>();
            for (String name : List.of("가", "나")) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return call(PROPOSE, requested(TITLE + " 동시 " + name));
                }));
            }
            start.countDown();
            List<Boolean> errors = new ArrayList<>();
            for (Future<JsonNode> each : calls) {
                errors.add(isError(each.get()));
            }
            assertThat(errors).containsExactlyInAnyOrder(false, true);
        }
        assertThat(rows()).hasSize(10);
    }


    @Test
    @DisplayName("제안을 받아들이려는 사이 화면에서 먼저 거절하면 그 거절을 덮지 않고 새 할 일로 적는다")
    void doesNotOverwriteRejectionCommittedFirst() throws Exception {
        askedByHuman();
        call(PROPOSE, suggested(TITLE));
        UUID proposal = onlyRow().publicId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> screen = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                FollowUp row = followUps.findByPublicIdAndUserIdForUpdate(proposal, dad.id()).orElseThrow();
                row.reject(Instant.now());
                followUps.saveAndFlush(row);
                locked.countDown();
                try {
                    release.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }));
            locked.await();
            Future<JsonNode> agent = pool.submit(() -> call(PROPOSE, requested(TITLE)));
            Thread.sleep(300);
            release.countDown();
            screen.get();

            assertThat(text(agent.get())).startsWith(OPENED).contains(HABIT_CHECK);
        }
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.REJECTED, FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("기본 대화의 지금 session 에서 바깥 글을 읽었으면 끝내기는 할 일을 바꾸지 않고 확인 카드를 만들며 시킨 할 일도 제안으로 남는다")
    void roomTodayExternalReadBlocksDirectWrites() throws Exception {
        String today = openFollowUpAndRoomDays();
        readOutsideIn(today, Instant.now().minusSeconds(600));

        assertRoomJudgedExternal(today);
    }


    @Test
    @DisplayName("기본 대화의 바로 앞 session 에서 바깥 글을 읽었으면 그 요약이 오늘 이어지므로 끝내기와 적기를 바로 하지 않는다")
    void roomYesterdayExternalReadBlocksDirectWrites() throws Exception {
        String today = openFollowUpAndRoomDays();
        readOutsideIn(yesterday, Instant.now().minusSeconds(86_400 - 60));

        assertRoomJudgedExternal(today);
    }


    @Test
    @DisplayName("기본 대화에서 바깥 글을 그저께 session 에서만 읽었으면 오늘 끝내기와 시킨 할 일은 바로 처리된다")
    void roomOlderExternalReadAllowsDirectWrites() throws Exception {
        String today = openFollowUpAndRoomDays();
        readOutsideIn(dayBefore, Instant.now().minusSeconds(172_800 - 60));
        repliedToTransferAt(Instant.now().minusSeconds(172_800 - 120), dayBefore, Instant.now().minusSeconds(172_800 - 120));

        JsonNode done = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)), today);
        assertThat(isError(done)).as(text(done)).isFalse();
        assertThat(text(done)).contains("\"status\":\"done\"");
        JsonNode proposed = call(PROPOSE, requested(OTHER_TITLE), today);
        assertThat(text(proposed)).as("그저께 바깥 글은 오늘 적기를 막지 않는다").startsWith(OPENED).contains(HABIT_CHECK);
        assertThat(rows()).extracting(FollowUp::status).containsExactly(FollowUpStatus.DONE, FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("기본 대화의 지금 session 에서 옮겨 온 줄에 답장했으면 바깥 글을 읽은 것으로 보고 끝내기와 적기를 바로 하지 않는다")
    void roomReplyToTransferBlocksDirectWrites() throws Exception {
        String today = openFollowUpAndRoomDays();
        repliedToTransferAt(Instant.now(), today, Instant.now().minusSeconds(30));

        assertRoomJudgedExternal(today);
    }


    @Test
    @DisplayName("바로 앞 session 의 첫 질문이 옮겨 온 줄에 답장했으면 그 질문이 실행보다 먼저 저장됐어도 오늘 끝내기와 적기를 바로 하지 않는다")
    void roomYesterdayReplyBeforeFirstRunBlocksDirectWrites() throws Exception {
        String today = openFollowUpAndRoomDays();
        repliedToTransferAt(Instant.now().minusSeconds(86_400 + 10), yesterday, Instant.now().minusSeconds(86_400));

        assertRoomJudgedExternal(today);
    }


    @Test
    @DisplayName("어제 바깥 글을 읽은 뒤 / 스킬로 맡긴 실행이 새 session 으로 돌았어도 그 실행을 바로 앞 session 으로 보지 않아 오늘 끝내기와 적기를 바로 하지 않는다")
    void roomUnparentedDelegationIsNotPreviousSession() throws Exception {
        String today = openFollowUpAndRoomDays();
        readOutsideIn(yesterday, Instant.now().minusSeconds(86_400 - 60));
        executions.save(roomRun(McpCallSigner.newRoot(), Instant.now().minusSeconds(3600))
            .hermesRunId("run-room-skill")
            .delegationKey("skill-" + UUID.randomUUID())
            .build());

        assertRoomJudgedExternal(today);
    }


    @Test
    @DisplayName("기본 대화의 바로 앞 session 을 찾지 못하면 대화 전체를 보아 예전에 읽은 바깥 글로도 바로 처리하지 않는다")
    void roomWithoutPreviousSessionLooksAtWholeConversation() throws Exception {
        askedByHuman();
        call(PROPOSE, requested(TITLE));
        room = conversations.save(Conversation.startedForRoom(dad.id(), "기본 대화", agent.id(), Instant.now().minusSeconds(345_600)));
        AgentExecution old = executions.save(roomRun(null, Instant.now().minusSeconds(259_200)).hermesRunId("run-room-old").build());
        toolStarted(old.id(), "web_search");
        String today = McpCallSigner.newRoot();
        room.assignNewSession(today);
        conversations.save(room);
        askedInRoom(today);

        assertRoomJudgedExternal(today);
    }


    /** 이 대화의 다른 실행들이 스스로 낸 제안 셋을 답을 기다리는 채로 둔다. */
    private void fillProposals() {
        for (int i = 1; i <= 3; i++) {
            AgentExecution other = McpCallSigner.running(
                executions, agents, dad.id(), conversation.id(), PROFILE, McpCallSigner.newRoot());
            followUpService.propose(current(dad), conversation.id(), other.id(), "기다리는 제안 " + i, null, false,
                new ProposalText("반납일이 금요일이에요.", "Gmail", "목요일 저녁에 다시 알려 드려요.", "목요일 저녁에 책 반납을 알려 줘"));
        }
    }


    private void askedByHuman() {
        asked(ChatMessage.fromUser(conversation.id(), dad.id(), "할 일로 적어 줘", Instant.now()));
    }


    /** 제안의 key 로 대화에서 시작했다고 부른다. */
    private ObjectNode startedInChat(String reference) {
        return json.createObjectNode().put("follow_up", reference).put("started", true);
    }


    /** 그 메시지를 지금 실행의 질문으로 남긴다. */
    private ChatMessage asked(ChatMessage message) {
        ChatMessage question = messages.save(message);
        questions.link(run.id(), question.id());
        return question;
    }


    private ObjectNode doneSaying(String reference, String userSaid) {
        return json.createObjectNode().put("follow_up", reference).put("user_said", userSaid);
    }


    private void assertConfirmedOnly(JsonNode result) {
        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("\"status\":\"confirm\"");
        assertThat(onlyRow().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(cardEvents()).isEqualTo(1);
    }


    /**
     * 요청자의 챙기는 할 일 하나를 적고, 그저께와 어제와 오늘 session 을 가진 기본 대화를 만든다. 그저께와 어제에는 사람이 보낸 turn 이
     * 하나씩 있고, 오늘 session 에서 지금 사람이 보낸 turn 이 돈다. 서명할 오늘 session 을 돌려준다.
     */
    private String openFollowUpAndRoomDays() throws Exception {
        askedByHuman();
        assertThat(text(call(PROPOSE, requested(TITLE)))).startsWith(OPENED).contains(HABIT_CHECK);
        room = conversations.save(Conversation.startedForRoom(dad.id(), "기본 대화", agent.id(), Instant.now().minusSeconds(259_200)));
        dayBefore = McpCallSigner.newRoot();
        yesterday = McpCallSigner.newRoot();
        String today = McpCallSigner.newRoot();
        executions.save(roomRun(dayBefore, Instant.now().minusSeconds(172_800)).hermesRunId("run-room-day-before").build());
        executions.save(roomRun(yesterday, Instant.now().minusSeconds(86_400)).hermesRunId("run-room-yesterday").build());
        room.assignNewSession(today);
        conversations.save(room);
        askedInRoom(today);
        return today;
    }


    /**
     * 그 시각에 옮겨 온 줄에 답장한 사용자 메시지를 남기고, 그 session 에서 {@code runAt} 에 시작한 루트 실행에 잇는다. 질문은 실행보다 먼저
     * 저장될 수 있다.
     */
    private void repliedToTransferAt(Instant askedAt, String session, Instant runAt) {
        ChatMessage transfer = messages.save(ChatMessage.fromSystem(
            room.id(), RoomLines.transferred("「Gmail 담당」 이 새 메일을 살펴봤어요", "새 메일이 왔어요"), askedAt.minusSeconds(60)));
        ChatMessage reply = messages.save(ChatMessage.fromUser(room.id(), dad.id(), "이거 할 일로 적어 줘", askedAt)
            .replyTo(new ReplyRef(transfer.id(), null, null)));
        AgentExecution replied = executions.save(roomRun(session, runAt).hermesRunId("run-room-reply-" + runAt.toEpochMilli()).build());
        questions.link(replied.id(), reply.id());
    }


    /** 기본 대화의 그 session 에서 그 시각에 시작해 웹 검색을 한 루트 실행이다. */
    private void readOutsideIn(String session, Instant at) {
        AgentExecution reader = executions.save(roomRun(session, at).hermesRunId("run-room-read-" + at.toEpochMilli()).build());
        toolStarted(reader.id(), "web_search");
    }


    /** 기본 대화의 그 session 에서 지금 사람이 보낸 turn 이다. */
    private void askedInRoom(String session) {
        AgentExecution asked = executions.save(roomRun(session, Instant.now()).status(ExecutionStatus.RUNNING).build());
        ChatMessage question = messages.save(ChatMessage.fromUser(room.id(), dad.id(), "할 일 끝내 줘", Instant.now()));
        questions.link(asked.id(), question.id());
    }


    private AgentExecution.Builder roomRun(String session, Instant at) {
        return AgentExecution.builder()
            .userId(dad.id())
            .agentId(agent.id())
            .conversationId(room.id())
            .profileName(PROFILE)
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(at);
    }


    /** 기본 대화의 지금 turn 이 바깥 글을 읽은 대화로 판정되어 끝내기는 할 일을 바꾸지 않고 확인 카드를 만들고, 적기는 제안이 되었다. */
    private void assertRoomJudgedExternal(String today) throws Exception {
        JsonNode done = call(DONE, json.createObjectNode().put("follow_up", idOf(TITLE)), today);
        assertThat(isError(done)).as(text(done)).isFalse();
        assertThat(text(done)).contains("\"status\":\"confirm\"");
        assertThat(cardEvents()).isEqualTo(1);
        JsonNode proposed = call(PROPOSE, requested(OTHER_TITLE), today);
        assertThat(isError(proposed)).as(text(proposed)).isFalse();
        assertThat(text(proposed)).doesNotStartWith(OPENED);
        assertThat(rows()).as("앞의 할 일은 그대로 챙기는 중이고 새 할 일은 제안이다")
            .extracting(FollowUp::status).containsExactly(FollowUpStatus.OPEN, FollowUpStatus.PROPOSED);
    }


    private void toolStarted(Long executionId, String toolName) {
        events.save(ExecutionEvent.builder()
            .executionId(executionId)
            .sequence((int)events.count() + 1000)
            .eventType(ExecutionEventType.TOOL_STARTED)
            .toolName(toolName)
            .occurredAt(Instant.now())
            .build());
    }


    private AppUser user(String name) {
        AppUser saved = users.save(
            AppUser.of("mcp-follow-up-direct-" + UUID.randomUUID() + "@example.com", name, 1L, UserRole.MEMBER));
        return saved;
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private ObjectNode requested(String title) {
        return json.createObjectNode().put("title", title).put("requested", true);
    }


    /** 비서가 스스로 낸 제안의 인자다. 카드에 보일 글과 시작 글이 모두 있다. */
    private ObjectNode suggested(String title) {
        return json.createObjectNode().put("title", title).put("reason", "반납일이 금요일이에요.").put("source", "Gmail")
            .put("offer", "목요일 저녁에 다시 알려 드려요.").put("start_text", "목요일 저녁에 책 반납을 알려 줘");
    }


    private JsonNode callDoneAndCheckRecordedStatus(String reference, String status) throws Exception {
        ObjectNode context = McpCallSigner.context(token, DONE, root);
        ObjectNode arguments = json.createObjectNode().put("follow_up", reference);
        arguments.set("_fos_ctx", context);
        JsonNode result = call(DONE, arguments);

        var event = new RunEvent(RunEventKind.TOOL_COMPLETED, null, "mcp__fos_assistant__follow_up_done", null,
            null, false, null, null, null, null, null, null, null, null, null, null, null, context.path("tool_call_id").asString());
        assertThat(toolDetails.withSite(run.id(), event).detail()).isEqualTo(status);
        return result;
    }


    private JsonNode call(String tool, ObjectNode arguments) throws Exception {
        return call(tool, arguments, root);
    }


    private JsonNode call(String tool, ObjectNode arguments, String rootSession) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, rootSession)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult(tool, body.path("result"));
        }
        return body;
    }


    /** 요청자의 확인 카드가 생김 사건 수다. */
    private int cardEvents() {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND subject_type = 'FOLLOW_UP_CONFIRM' AND event_type = 'SURFACED'",
            Integer.class, dad.id());
    }


    private List<FollowUp> rows() {
        return followUps.findByUserIdAndStatusInOrderByIdAsc(dad.id(), List.of(FollowUpStatus.values()));
    }


    private String idOf(String title) {
        return rows().stream().filter(row -> row.title().equals(title)).findFirst().orElseThrow().publicId().toString();
    }


    private FollowUp onlyRow() {
        List<FollowUp> rows = rows();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }
}
