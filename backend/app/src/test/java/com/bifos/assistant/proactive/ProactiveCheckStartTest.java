package com.bifos.assistant.proactive;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient.HermesSkill;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.presentation.ProactiveCheckController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.SmallExecutionLimit;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 살펴보기 시작 경로 {@code POST /api/v1/agents/{code}/proactive-check/runs} 의 응답과 거절을 본다.
 *
 * <p>사용자 실행 한도를 2 로 둔다. 다른 두 대화의 turn 을 붙잡으면 사용자 자리가 없다. Hermes 의 실행, 스트림, toolset, 스킬 목록은
 * 대역이고 모든 데이터는 합성이다.
 */
@BackendIntegrationTest
@SmallExecutionLimit
@LongProactiveCheckTimeouts
class ProactiveCheckStartTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    ProactiveCheckService service;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatService chat;

    @Autowired
    Clock clock;

    @Autowired
    TurnCancellation turns;

    @Autowired
    HermesRunsClient hermes;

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
    ExecutionEventRepository executionEvents;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TransactionTemplate transactions;

    /** 실제 Hermes 를 부르지 않도록 켜진 toolset 을 대역으로 둔다. */
    @Autowired
    HermesToolsetClient toolsets;

    /** 켜진 스킬 목록을 대역으로 둔다. */
    @Autowired
    HermesSkillClient skillClient;

    /** 실제 스트림 주소로 연결하지 않게 대역으로 둔다. */
    @Autowired
    HermesRunEventStream eventStream;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final List<TurnHandle> held = new ArrayList<>();
    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdAgents = new ArrayList<>();
    private MockMvc mvc;
    private CurrentUser owner;
    private Agent agent;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willReturn(HermesRunResult.of(
            "run-start",
            null,
            "completed",
            "<fos-check-result>{\"version\":1,\"outcome\":\"NOTHING_NEW\"}</fos-check-result>",
            "model",
            "provider",
            TokenUsage.empty()));
        mvc = MockMvcBuilders.standaloneSetup(new ProactiveCheckController(service, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "fos-assistant"));
        when(skillClient.list(anyString())).thenReturn(List.of(new HermesSkill("proactive-check", "살펴보기", true)));
        owner = user("owner");
        agent = agent(owner, AgentVisibility.PRIVATE);
        when(currentUser.require()).thenReturn(owner);
    }


    @AfterEach
    void tearDown() {
        held.forEach(turns::close);
        List<Conversation> owned = conversations.findAll().stream()
            .filter(conversation -> createdUsers.contains(conversation.userId()))
            .toList();
        owned.forEach(conversation -> awaitIdle(conversation.id()));
        List<Long> conversationIds = owned.stream().map(Conversation::id).toList();
        checks.deleteAll(checks.findAll().stream()
            .filter(check -> createdUsers.contains(check.userId()))
            .toList());
        List<AgentExecution> ownExecutions = executions.findAll().stream()
            .filter(execution -> createdUsers.contains(execution.userId()))
            .toList();
        executionEvents.deleteAll(executionEvents.findAll().stream()
            .filter(event -> ownExecutions.stream()
                .anyMatch(execution -> execution.id().equals(event.executionId())))
            .toList());
        executions.deleteAll(ownExecutions);
        transactions.executeWithoutResult(status -> {
            conversationIds.forEach(id -> messages.deleteAll(messages.findByConversationIdOrderByIdAsc(id)));
            conversations.deleteAllById(conversationIds);
        });
        agents.deleteAllById(createdAgents);
        users.deleteAllById(createdUsers);
    }


    @Test
    @DisplayName("하루 한도를 다 쓴 사용자가 단추로 연 살펴보기는 409 SHARED_QUOTA_EXHAUSTED 이고 자리도 살펴보기 줄도 남기지 않는다")
    void rejectsManualCheckWhenSharedQuotaIsExhausted() throws Exception {
        quotas.changeLimit(owner.id(), 0L);

        mvc.perform(post("/api/v1/agents/{code}/proactive-check/runs", agent.code()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SHARED_QUOTA_EXHAUSTED"));

        assertThat(ownersConversations()).isEmpty();
        assertThat(checks.findAll()).noneMatch(check -> check.userId().equals(owner.id()));
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("단추, 매일 깨우기, 사건 감지 모두 살펴보기마다 새 점검 자리에서 돌고 끝나면 그 자리가 지운 것이 된다")
    void startsWith202InNewSpotEachTime() throws Exception {
        started();
        Long firstSpot = latestSpot().id();
        awaitClosed(firstSpot);

        service.start(owner, agent.code(), CheckTrigger.SCHEDULED);
        awaitClosed(latestSpot().id());

        service.startEvent(owner, agent.code(), new EventBatch(1L, "gmail", "메일", "메일", "https://mail.test/{id}", 1, List.of("m1")),
            check -> {
            });
        awaitClosed(latestSpot().id());

        List<Conversation> owned = ownersConversations();
        assertThat(owned).as("세 살펴보기의 자리").hasSize(3)
            .allSatisfy(conversation -> {
                assertThat(conversation.purpose()).isEqualTo(ConversationPurpose.CHECK_RUN);
                assertThat(conversation.deletedAt()).as("끝난 살펴보기가 지운 자리").isNotNull();
            });
        assertThat(latestSpot().id()).as("이어 쓰지 않는다").isNotEqualTo(firstSpot);
    }


    @Test
    @DisplayName("막는 까닭이 있으면 409 PROACTIVE_CHECK_UNAVAILABLE 이고 점검 대화를 만들지 않는다")
    void rejectsBlockedAgentWithoutCreatingConversation() throws Exception {
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "other-mcp"));

        mvc.perform(post("/api/v1/agents/{code}/proactive-check/runs", agent.code()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PROACTIVE_CHECK_UNAVAILABLE"));

        assertThat(ownersConversations()).as("만든 대화").isEmpty();
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("셸 계열과 위임, 되묻기 toolset 이 켜져 있어도 202 로 시작하고 살펴보기 줄에 쓰기 허용 참을 적는다")
    void startsWithShellDelegationAndClarify() throws Exception {
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "terminal", "file", "code_execution", "delegation", "clarify", "cronjob"));

        started();
        awaitIdle(latestSpot().id());

        Conversation conversation = latestSpot();
        assertThat(checks.findAll().stream()
            .filter(check -> check.conversationId().equals(conversation.id()))
            .map(ProactiveCheck::writesAllowed)
            .toList())
                .as("살펴보기 줄의 쓰기 허용 값")
                .containsExactly(true);
    }


    @Test
    @DisplayName("사용자 자리가 없으면 409 USER_BUSY 이고 새 점검 대화가 남지 않는다")
    void rejectsUserBusyWithoutLeavingConversation() throws Exception {
        Conversation first = conversations.save(Conversation.startedBy(owner.id(), "첫 대화", agent.id(), Instant.now()));
        Conversation second = conversations.save(Conversation.startedBy(owner.id(), "둘째 대화", agent.id(), Instant.now()));
        held.add(turns.open(owner.id(), first.id()));
        held.add(turns.open(owner.id(), second.id()));

        mvc.perform(post("/api/v1/agents/{code}/proactive-check/runs", agent.code()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("USER_BUSY"));

        assertThat(ownersConversations())
            .extracting(Conversation::id)
            .containsExactlyInAnyOrder(first.id(), second.id());
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("같은 에이전트의 살펴보기가 돌고 있으면 409 CONVERSATION_BUSY 이고 새 자리를 만들지 않는다")
    void rejectsWhenSameAgentCheckRunning() throws Exception {
        Conversation running = conversations.save(
            Conversation.startedForCheckRun(owner.id(), "먼저 살펴보기 · 커리어", agent.id(), Instant.now()));
        checks.save(ProactiveCheck.started(owner.id(), agent.id(), running.id(), CheckTrigger.MANUAL, false, Instant.now()));

        mvc.perform(post("/api/v1/agents/{code}/proactive-check/runs", agent.code()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONVERSATION_BUSY"));

        assertThat(ownersConversations()).extracting(Conversation::id).containsExactly(running.id());
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("지운 자리에 남은 열지 않은 보고가 있으면 예약 살펴보기는 모델을 부르지 않고 UNREAD_REPORT 로 끝나고 지우지 않은 자리를 남기지 않는다")
    void skipsScheduledCheckWhenReportIsUnread() {
        Conversation conversation = conversations.save(
            Conversation.startedForCheckRun(owner.id(), "먼저 살펴보기 · 커리어", agent.id(), Instant.now()));
        transactions.executeWithoutResult(status -> conversations.closeCheckRun(conversation.id(), Instant.now()));
        ProactiveCheck report = checks.save(ProactiveCheck.started(
            owner.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, false, Instant.now()));
        report.succeed(
            CheckOutcome.FINDINGS,
            0,
            0,
            Instant.now());
        checks.save(report);
        transactions.executeWithoutResult(status -> checks.recordReport(report.id(), "{}", null));
        int receivedBefore = stub().received().size();

        service.start(owner, agent.code(), CheckTrigger.SCHEDULED);

        ProactiveCheck skipped = latestCheck();
        assertThat(skipped.skippedReason()).isEqualTo(CheckSkippedReason.UNREAD_REPORT);
        assertThat(skipped.conversationId()).as("새 자리에 적는다").isNotEqualTo(conversation.id());
        assertThat(ownersConversations()).as("지우지 않은 자리").allSatisfy(each -> assertThat(each.deletedAt()).isNotNull());
        assertThat(skipped.rootExecutionId()).isNull();
        assertThat(stub().received()).hasSize(receivedBefore);
    }


    @Test
    @DisplayName("기본 대화를 읽으면 그 전에 끝난 열지 않은 보고가 열려 예약 살펴보기가 UNREAD_REPORT 로 건너뛰지 않는다")
    void readingRoomOpensUnreadReports() {
        primaries.make(owner, agent);
        Conversation conversation = conversations.save(
            Conversation.startedForCheckRun(owner.id(), "먼저 살펴보기 · 커리어", agent.id(), Instant.now()));
        ProactiveCheck report = checks.save(ProactiveCheck.started(
            owner.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, false, clock.instant().minusSeconds(120)));
        report.succeed(
            CheckOutcome.FINDINGS,
            0,
            0,
            clock.instant().minusSeconds(60));
        checks.save(report);
        transactions.executeWithoutResult(status -> checks.recordReport(report.id(), "{}", null));

        chat.history(owner, rooms.findOrCreate(owner).id(), MessageCursor.ALL).messages();

        assertThat(checks.findById(report.id()).orElseThrow().reportOpenedAt()).as("기본 대화를 읽어 연 보고").isNotNull();
        service.start(owner, agent.code(), CheckTrigger.SCHEDULED);
        awaitIdle(latestCheck().conversationId());
        assertThat(latestCheck().skippedReason()).isNull();
    }


    @Test
    @DisplayName("다른 사용자의 비공개 에이전트는 404 AGENT_NOT_FOUND 이고 Hermes 를 부르지 않는다")
    void othersPrivateAgentIsNotFound() throws Exception {
        CurrentUser other = user("other");
        when(currentUser.require()).thenReturn(other);

        mvc.perform(post("/api/v1/agents/{code}/proactive-check/runs", agent.code()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("AGENT_NOT_FOUND"));

        verifyNoInteractions(toolsets, skillClient);
        assertThat(stub().received()).isEmpty();
    }


    private void started() throws Exception {
        mvc.perform(post("/api/v1/agents/{code}/proactive-check/runs", agent.code()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.started").value(true))
            .andExpect(jsonPath("$.conversationId").doesNotExist());
    }


    /** owner 가 agent 로 연 마지막 살펴보기의 자리다. */
    private Conversation latestSpot() {
        return conversations.findById(latestCheck().conversationId()).orElseThrow();
    }


    private List<Conversation> ownersConversations() {
        return conversations.findAll().stream()
            .filter(conversation -> conversation.userId().equals(owner.id()))
            .toList();
    }


    private CurrentUser user(String name) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser saved = users.save(AppUser.of(name + "-" + suffix + "@example.com", name, 1L, UserRole.MEMBER));
        createdUsers.add(saved.id());
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private Agent agent(CurrentUser user, AgentVisibility visibility) {
        String code = "start-" + UUID.randomUUID();
        Agent saved = agents.save(Agent.of(
            code,
            "커리어",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            visibility,
            user.id()));
        createdAgents.add(saved.id());
        return saved;
    }


    /** 살펴보기가 끝나 그 자리를 지운 것으로 적을 때까지 기다린다. 잠금을 푼 뒤 지우므로 잠금이 풀린 것만으로는 부족하다. */
    private void awaitClosed(Long conversationId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (conversations.findById(conversationId).orElseThrow().deletedAt() == null) {
            if (System.nanoTime() > deadline) {
                fail("자리 %d 가 %s 안에 지운 것이 되지 않았다", conversationId, WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리다 끊겼다");
            }
        }
    }


    /**
     * 그 대화에 도는 turn 이 없어질 때까지 기다린 뒤 배경 작업도 끝나기를 기다린다. 결과 메시지와 자리 정리는 잠금을 푼 뒤 같은 배경 작업에서
     * 일어난다. 제한 시간을 넘으면 실패한다.
     */
    private void awaitIdle(Long conversationId) {
        awaitTurn(conversationId);
        try {
            backgroundTasks.awaitIdle(WAIT_LIMIT);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }


    private void awaitTurn(Long conversationId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversationId).running()) {
            if (System.nanoTime() > deadline) {
                fail("대화 %d 의 turn 이 %s 안에 끝나지 않았다", conversationId, WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }


    /** owner 가 agent 로 연 마지막 살펴보기 줄이다. */
    private ProactiveCheck latestCheck() {
        return checks.findAll().stream()
            .filter(check -> check.userId().equals(owner.id()) && check.agentId().equals(agent.id()))
            .max(Comparator.comparing(ProactiveCheck::id))
            .orElseThrow();
    }
}
