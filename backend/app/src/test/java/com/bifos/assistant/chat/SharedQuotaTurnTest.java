package com.bifos.assistant.chat;

import static com.bifos.assistant.testsupport.PersonalAccountChoice.PERSONAL_PROVIDER;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.SHARED_PROVIDER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.reply.application.dto.AskAnswerMark;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.PersonalAccountChoice;
import com.bifos.assistant.testsupport.TestAutoTurnResultSource;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;

/**
 * 오늘 공용 한도를 다 쓴 사용자의 대화 turn 이 시작 종류마다 어떻게 되는지 본다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류" 와 "한도 판정").
 *
 * <p>대화와 사용자 기본은 공용이다. 넘길 구독이 없는 경우는 토큰을 지운 상태로 만든다.
 */
@BackendIntegrationTest
class SharedQuotaTurnTest {

    private static final Long GROUP_ID = 9_000_000_079L;
    /** 2026-11-11 10:00 과 다음 날 09:00 (Asia/Seoul) 이다. */
    private static final Instant DAY_ONE = Instant.parse("2026-11-11T01:00:00Z");
    private static final Instant DAY_TWO = Instant.parse("2026-11-12T00:00:00Z");
    private static final String SUMMARY_MARK = "[대화 요약 요청]";
    private static final String CARD = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";

    @Autowired
    ApplicationContext context;

    @Autowired
    ChatService chat;

    @Autowired
    RoomConversations rooms;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    PendingMessageStore pendingStore;

    @Autowired
    NextTurnDispatcher dispatcher;

    @Autowired
    TurnCancellation turns;

    @Autowired
    TestAutoTurnResultSource testResults;

    @Autowired
    TestClock clock;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    NotificationService notificationService;

    private CurrentUser member;
    private Conversation room;
    private PersonalAccountChoice account;


    @BeforeEach
    void setUp() {
        clock.set(DAY_ONE);
        stub().reset();
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "답", "model", null, TokenUsage.empty()));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser user = users.save(AppUser.of("quota-" + suffix + "@example.com", "사용자A", GROUP_ID, UserRole.MEMBER));
        member = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        String code = "quota-" + suffix;
        Agent agent = primaries.make(user, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, member.id())));
        account = new PersonalAccountChoice(context, member, agent);
        room = rooms.findOrCreate(member);
        send("첫 질문");
        assertThat(providers()).as("한도가 남아 공용으로 돈다").containsExactly(SHARED_PROVIDER);
        quotas.changeLimit(member.id(), 0L);
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));
        testResults.reset();
        account.clear();
        clock.reset();
    }


    @Test
    @DisplayName("새 글은 넘길 구독이 없으면 대화방 요약, 질문, 실행을 하나도 남기지 않고 거절하고, 한도를 올리면 바로 공용으로 돈다")
    void refusesNewRequestWithoutLeavingAnything() {
        account.removeSubscription();
        clock.set(DAY_TWO);
        List<Long> lines = lines();
        long runs = executions.count();
        int sent = stub().received().size();

        assertExhausted(() -> send("새 부탁"));

        assertThat(lines()).isEqualTo(lines);
        assertThat(executions.count()).isEqualTo(runs);
        assertThat(stub().received()).as("요약도 보내지 않는다").hasSize(sent);

        quotas.changeLimit(member.id(), 1_000_000L);
        send("새 부탁");
        assertThat(providers().getLast()).isEqualTo(SHARED_PROVIDER);
    }


    @Test
    @DisplayName("구독이 있는 사용자의 새 글은 대화방 요약까지 그 구독으로 돌고 대화가 고른 계정은 바뀌지 않는다")
    void switchesNewRequestAndItsSummary() {
        account.choose(room.id(), false);
        clock.set(DAY_TWO);
        int sent = stub().received().size();

        send("새 부탁");

        List<HermesRunCommand> after = stub().received().subList(sent, stub().received().size());
        assertThat(after).extracting(command -> command.input().contains(SUMMARY_MARK)).containsExactly(true, false);
        assertThat(after).extracting(HermesRunCommand::provider).containsOnly(PERSONAL_PROVIDER);
        assertThat(executions.findAll().stream().filter(row -> row.userId().equals(member.id()))
            .sorted(Comparator.comparing(AgentExecution::id)).skip(1)).extracting(AgentExecution::quotaScope).containsOnly(QuotaScope.PERSONAL);
        assertThat(conversations.findById(room.id()).orElseThrow().modelCategory()).as("저장한 선택은 그대로다").isNull();
        assertThat(switchedNotices()).as("요약과 답이 함께 넘어가도 알림은 하나다").hasSize(1);
    }


    @Test
    @DisplayName("자기 구독으로 넘어간 알림은 그날 처음에만 가고, 읽은 뒤에도 그날은 다시 가지 않으며, 다음 날 0시가 지나면 다시 간다")
    void announcesSwitchOncePerDay() {
        account.choose(room.id(), false);
        assertThat(switchedNotices()).isEmpty();

        send("새 부탁");
        assertThat(switchedNotices()).singleElement().satisfies(notice -> {
            assertThat(notice.title()).isEqualTo("오늘은 내 AI 구독으로 이어 가요");
            assertThat(notice.body()).contains("한국 시간 0시부터");
            assertThat(notice.targetType()).isEqualTo(NotificationTargetType.AI_SUBSCRIPTION);
        });
        notificationService.markAllRead(member);
        send("또 새 부탁");
        assertThat(switchedNotices()).hasSize(1);

        clock.set(DAY_TWO);
        send("다음 날 부탁");
        assertThat(switchedNotices()).hasSize(2);
    }


    private List<Notification> switchedNotices() {
        return notifications.findByUserIdOrderByCreatedAtDescIdDesc(member.id(), PageRequest.of(0, 20)).stream()
            .filter(notice -> notice.kind() == NotificationKind.SHARED_QUOTA_SWITCHED).toList();
    }


    @Test
    @DisplayName("다시 시도는 새 요청이라 거절되고 질문은 남아 구독이 생기면 다시 누를 수 있다")
    void refusesRetryAndKeepsQuestion() {
        account.removeSubscription();
        messages.save(ChatMessage.fromUser(room.id(), member.id(), "답 없는 질문", clock.instant()));
        List<Long> lines = lines();

        assertExhausted(() -> chat.retryQuestion(member, room.id(), event -> {
        }));

        assertThat(lines()).isEqualTo(lines);
        quotas.changeLimit(member.id(), null);
        chat.retryQuestion(member, room.id(), event -> {
        });
        assertThat(messages.findByConversationIdOrderByIdAsc(room.id()).getLast().content()).isEqualTo("답");
    }


    @Test
    @DisplayName("대기 줄에서 이어 하기 글은 시작한 공용 계정으로 나가고, 새 글은 거절돼 멈춘 채 남는다")
    void queueKeepsNewTextAndSendsContinuation() throws InterruptedException {
        account.removeSubscription();
        Long origin = originExecution();
        int sent = stub().received().size();
        pendingStore.change(room.id(), queue -> queue.append("새 글", clock.instant())
            .append("이어 할 글", clock.instant(), null, null, PlanEdit.NONE, TextSource.CARD, origin, false, Followed.of(origin)));

        dispatcher.tryNext(room.id());
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));

        assertThat(stub().received().subList(sent, stub().received().size())).singleElement().satisfies(command -> {
            assertThat(command.input()).contains("이어 할 글").doesNotContain("새 글");
            assertThat(command.provider()).isEqualTo(SHARED_PROVIDER);
        });
        PendingMessages queue = pendingStore.read(room.id());
        assertThat(queue.items()).extracting(item -> item.content()).containsExactly("새 글");
        assertThat(queue.held()).as("0시에 저절로 보내지 않는다").isTrue();
        pendingStore.change(room.id(), left -> left.without(left.ids()));
    }


    @Test
    @DisplayName("질문 카드의 답, 넘기기 카드를 마친 뒤와 그만둔 뒤의 답, 맡긴 일의 결과는 한도를 다 써도 시작한 공용 계정으로 돌고 구독으로 넘기지 않는다")
    void continuationsRunOnStartingAccount() {
        Long origin = originExecution();
        ChatMessage card = messages.save(ChatMessage.fromAssistant(room.id(), CARD, origin, clock.instant()));
        int sent = stub().received().size();

        chat.stream(member, room.id(), "가게: 시장", null, List.of(), null, null, PlanEdit.NONE, TextSource.PERSON, AskAnswerMark.of(true, card.id()), event -> {
        });
        chat.runContinuation(member, room.id(), null, "이어서 한다", origin, event -> {
        });
        chat.runStopReply(member, room.id(), null, "그만뒀다고 답한다", origin, event -> {
        });
        testResults.offer(room.id(), new AutoTurnResult("결과", "결과 알림", "결과 본문").following(origin));
        deliver();

        assertThat(stub().received().subList(sent, stub().received().size())).extracting(HermesRunCommand::provider)
            .containsExactly(SHARED_PROVIDER, SHARED_PROVIDER, SHARED_PROVIDER, SHARED_PROVIDER);
    }


    @Test
    @DisplayName("품질 평가의 글은 한도를 보지 않고 공용으로 돈다")
    void evaluationIgnoresQuota() {
        chat.streamEvaluation(member, room.id(), "평가 문항", List.of(), null, event -> {
        });

        assertThat(providers().getLast()).isEqualTo(SHARED_PROVIDER);
        assertThat(executions.findById(originExecution()).orElseThrow().quotaScope()).isEqualTo(QuotaScope.EVALUATION);
    }


    private void deliver() {
        TurnHandle handle = turns.open(member.id(), room.id());
        try {
            chat.runDelegationResults(member, room.id(), handle, event -> {
            }, deferred -> {
            });
        } finally {
            turns.close(handle);
        }
    }


    private void send(String text) {
        chat.stream(member, room.id(), text, null, event -> {
        });
    }


    private static void assertExhausted(ThrowingCallable request) {
        assertThatThrownBy(request).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SHARED_QUOTA_EXHAUSTED));
    }


    /** 이 사용자의 마지막 실행이다. */
    private Long originExecution() {
        return executions.findAll().stream().filter(row -> row.userId().equals(member.id())).map(AgentExecution::id)
            .max(Comparator.naturalOrder()).orElseThrow();
    }


    private List<Long> lines() {
        return messages.findByConversationIdOrderByIdAsc(room.id()).stream().map(ChatMessage::id).toList();
    }


    private List<String> providers() {
        return stub().received().stream().map(HermesRunCommand::provider).toList();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
