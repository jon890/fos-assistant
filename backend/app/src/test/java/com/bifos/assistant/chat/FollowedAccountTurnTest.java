package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.GroupSettingId;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestAutoTurnResultSource;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
/**
 * 이미 시작한 일을 잇는 turn 이 원래 실행의 AI 계정으로 도는지 본다(docs/features/admin/usage-daily-quota/design.md 의 "이어 하기" 표).
 *
 * <p>대화와 사용자 기본은 늘 원래 실행과 반대 계정으로 둔다. 지금 고른 계정으로 돌면 실패한다.
 */
@BackendIntegrationTest
class FollowedAccountTurnTest {

    private static final Long GROUP_ID = 9_000_000_078L;
    private static final String CATEGORY = "personal-sub";
    private static final String PROVIDER = "personal-sub-provider";
    private static final String MODEL = "personal-model";
    private static final String SHARED_PROVIDER = "shared-provider";
    private static final String SHARED_MODEL = "shared-fast";
    private static final String CARD = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";


    /** 원래 실행이 돈 계정이다. */
    private enum Account {
        SHARED(QuotaScope.SHARED, SHARED_PROVIDER),
        PERSONAL(QuotaScope.PERSONAL, PROVIDER);


        private final QuotaScope scope;
        private final String provider;


        Account(QuotaScope scope, String provider) {
            this.scope = scope;
            this.provider = provider;
        }
    }


    @Autowired
    ChatService chat;

    @Autowired
    ModelTierService modelTiers;

    @Autowired
    ModelSettingStore settingStore;

    @Autowired
    GroupSettingRepository groupSettings;

    @Autowired
    ProviderCredentialStore credentialStore;

    @Autowired
    ModelProviderDeclarations declarations;

    @Autowired
    HermesModelClient modelClient;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    Clock clock;

    @Autowired
    PendingMessageService pending;

    @Autowired
    TurnCancellation turns;

    @Autowired
    PendingMessageStore pendingStore;

    @Autowired
    NextTurnDispatcher dispatcher;

    @Autowired
    TestAutoTurnResultSource testResults;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser member;
    private Agent agent;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "답", MODEL, null, TokenUsage.empty()));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser user = users.save(AppUser.of("followed-" + suffix + "@example.com", "사용자A", GROUP_ID, UserRole.MEMBER));
        member = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        String code = "followed-" + suffix;
        agent = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, member.id()));

        ModelProviderDeclaration declaration = new ModelProviderDeclaration(CATEGORY, "개인 구독", "개인 구독 이름", PROVIDER,
            List.of(new ModelProviderDeclaration.Model(MODEL, "Personal", List.of("low"))), List.of(), true,
            new ModelProviderDeclaration.Credential("^x$", 365, 30, "만드는 방법", List.of("안내")));
        doReturn(Optional.of(declaration)).when(declarations).find(CATEGORY);
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        // profile 의 기본 모델은 공용 provider 다. 개인 구독으로 두면 공용으로 돌아간 실행인지 구분할 수 없다.
        HermesModelCatalog catalog = new HermesModelCatalog("shared-provider", "shared-model",
            List.of(new HermesModelCatalog.Provider(PROVIDER, "개인 구독", List.of(MODEL), Map.of()),
                new HermesModelCatalog.Provider(SHARED_PROVIDER, "공용", List.of(SHARED_MODEL), Map.of())));
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(catalog);
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(catalog);
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(ModelTier.MEDIUM.ordinal(), new ModelSetting.Stop(ModelTier.MEDIUM, null, MODEL, "low"));
        settingStore.update(GROUP_ID,
            current -> current.withPersonal(CATEGORY, new ModelSetting.PersonalCategory(true, tiers)));
        credentialStore.put(member.id(),
            ProviderCredential.saved(CATEGORY, 1L, "sealed", "sk-a", Instant.now(clock), "r1"));
        List<ModelSetting.Stop> shared = new ArrayList<>(ModelSetting.emptyTiers());
        shared.set(ModelTier.MEDIUM.ordinal(), new ModelSetting.Stop(ModelTier.MEDIUM, SHARED_PROVIDER, SHARED_MODEL, "low"));
        settingStore.update(GROUP_ID, current -> current.withTiers(shared, ModelTier.MEDIUM));
        conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));
        testResults.reset();
        transactions.executeWithoutResult(status -> groupSettings.deleteById(new GroupSettingId(GROUP_ID, GroupSetting.MODEL)));
    }


    @ParameterizedTest(name = "원래 실행이 {0}")
    @EnumSource(Account.class)
    @DisplayName("맡긴 일의 결과를 전하는 답은 맡은 쪽이 아니라 일을 맡긴 turn 의 계정으로 돌고, 실패해 다시 전해도 같은 계정이다")
    void delegationResultFollowsDelegatingTurn(Account account) {
        AgentExecution root = execution(account, null);
        execution(other(account), root);
        chooseOther(account);
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "failed", null, MODEL, null, TokenUsage.empty()));

        assertThatThrownBy(this::deliver).isInstanceOf(ApiException.class);
        stub().willReturn(HermesRunResult.of("run-2", "sess-1", "completed", "답", MODEL, null, TokenUsage.empty()));
        chat.retryDelivery(member, conversation.id(), lastDelivery(), event -> {
        });

        assertThat(providers()).containsExactly(account.provider, account.provider);
    }


    @ParameterizedTest(name = "원래 실행이 {0}")
    @EnumSource(Account.class)
    @DisplayName("승인한 동작의 결과를 전하는 답은 승인을 청한 실행의 계정으로 돈다")
    void actionResultFollowsRequestingRun(Account account) {
        AgentExecution root = execution(account, null);
        chooseOther(account);
        offer("동작 결과", root);

        deliver();

        assertThat(providers()).containsExactly(account.provider);
    }


    @ParameterizedTest(name = "원래 실행이 {0}")
    @EnumSource(Account.class)
    @DisplayName("그만둔 뒤 마무리 답은 그만둔 실행 자신의 계정으로 돈다")
    void stopReplyFollowsStoppedRun(Account account) {
        AgentExecution stopped = execution(account, execution(other(account), null));
        chooseOther(account);

        chat.runStopReply(member, conversation.id(), null, "그만뒀다고 답한다", stopped.id(), event -> {
        });

        assertThat(providers()).containsExactly(account.provider);
    }


    @ParameterizedTest(name = "원래 실행이 {0}")
    @EnumSource(Account.class)
    @DisplayName("하위 실행이 띄운 넘기기 카드를 마친 뒤 잇는 답은 카드를 띄운 실행의 루트 계정으로 돈다")
    void continuationFollowsRootOfCard(Account account) {
        AgentExecution card = execution(other(account), execution(account, null));
        chooseOther(account);

        chat.runContinuation(member, conversation.id(), null, "이어서 한다", card.id(), event -> {
        });

        assertThat(providers()).containsExactly(account.provider);
    }


    @ParameterizedTest(name = "원래 실행이 {0}")
    @EnumSource(Account.class)
    @DisplayName("질문 카드의 답은 카드가 든 답의 계정으로 돌고, 카드의 답이 아닌 글은 대화가 고른 계정으로 돈다")
    void cardAnswerFollowsRunOfCard(Account account) {
        AgentExecution asked = execution(account, null);
        ChatMessage card = messages.save(ChatMessage.fromAssistant(conversation.id(), CARD, asked.id(), clock.instant()));
        chooseOther(account);

        answer(card, "가게: 시장");
        answer(null, "다른 일을 해 줘");

        assertThat(providers()).containsExactly(account.provider, other(account).provider);
    }


    @Test
    @DisplayName("카드의 답 앞에 다른 글이 먼저 저장됐어도 그 답을 카드의 답으로 남겨 같은 카드의 두 번째 답은 이어 하기로 보지 않는다")
    void answeredCardIsClosedEvenBehindAnotherText() throws InterruptedException {
        AgentExecution asked = execution(Account.PERSONAL, null);
        ChatMessage card = messages.save(ChatMessage.fromAssistant(conversation.id(), CARD, asked.id(), clock.instant()));
        chooseOther(Account.PERSONAL);
        pendingStore.change(conversation.id(), queue -> queue.withHeld(true));
        pending.enqueue(member, conversation.id(), "가게: 시장", false, null, PlanEdit.NONE, TextSource.PERSON, null, card.id());
        assertThat(pendingStore.read(conversation.id()).items()).singleElement().satisfies(item -> {
            assertThat(item.followed().executionId()).isEqualTo(asked.id());
            assertThat(item.replyMessageId()).isEqualTo(card.id());
        });
        // 답이 기다리는 동안 카드와 관계없는 글이 먼저 저장된다
        messages.save(ChatMessage.fromUser(conversation.id(), member.id(), "딴 얘기", clock.instant()));
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));
        pendingStore.change(conversation.id(), queue -> queue.withHeld(false));
        dispatcher.tryNext(conversation.id());
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));

        pendingStore.change(conversation.id(), queue -> queue.withHeld(true));
        pending.enqueue(member, conversation.id(), "가게: 마트", false, card.id(), PlanEdit.NONE, TextSource.PERSON, null, card.id());

        assertThat(providers()).containsExactly(PROVIDER);
        assertThat(pendingStore.read(conversation.id()).items()).singleElement()
            .satisfies(item -> assertThat(item.followed()).isEqualTo(Followed.NONE));
        pendingStore.change(conversation.id(), queue -> queue.without(queue.ids()));
    }


    @Test
    @DisplayName("줄에 공용 카드, 자기 구독 카드, 새 글이 함께 기다리면 잇는 글부터 계정마다 나눠 보내고 새 글은 마지막에 보낸다")
    void queueIsSentPerAccount() throws InterruptedException {
        AgentExecution shared = execution(Account.SHARED, null);
        AgentExecution personal = execution(Account.PERSONAL, null);
        chooseOther(Account.PERSONAL);
        pendingStore.change(conversation.id(), queue -> card(card(card(queue.append("새 글", clock.instant()), "공용 하나", shared), "공용 둘", shared),
            "구독 하나", personal));

        dispatcher.tryNext(conversation.id());
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));

        assertThat(providers()).containsExactly(SHARED_PROVIDER, PROVIDER, SHARED_PROVIDER);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()).stream().filter(line -> line.senderUserId() != null))
            .extracting(ChatMessage::content).containsExactly("공용 하나\n\n공용 둘", "구독 하나", "새 글");
    }


    @Test
    @DisplayName("따를 계정이 다른 결과가 함께 있으면 첫 결과의 계정 것만 전하고 나머지는 다음 turn 이 자기 계정으로 전한다")
    void resultsAreDeliveredPerAccount() {
        execution(Account.SHARED, execution(Account.PERSONAL, null));
        offer("공용 결과", execution(Account.SHARED, null));
        offer("구독 결과", execution(Account.PERSONAL, null));

        Set<DeliveryItemRef> deferred = deliver();
        assertThat(deferred).extracting(DeliveryItemRef::resultKey).containsExactly("공용 결과");
        assertThat(deliver()).isEmpty();

        assertThat(providers()).containsExactly(PROVIDER, SHARED_PROVIDER);
        assertThat(stub().received().getFirst().input()).contains("구독 결과 본문").doesNotContain("공용 결과 본문");
    }


    @Test
    @DisplayName("원래 실행의 구독을 더 쓸 수 없으면 공용으로 보내지 않고 오류로 멈추며, 공용으로 돈 일은 그대로 잇는다")
    void unusableSubscriptionStopsInsteadOfShared() {
        AgentExecution personal = execution(Account.PERSONAL, null);
        AgentExecution shared = execution(Account.SHARED, null);
        chooseOther(Account.PERSONAL);
        credentialStore.markRemoving(member.id(), CATEGORY);

        assertThatThrownBy(() -> resume(personal)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_CATEGORY_UNAVAILABLE));
        offer("구독 결과", personal);
        assertThatThrownBy(this::deliver).isInstanceOf(ApiException.class);
        assertThat(stub().received()).isEmpty();

        testResults.reset();
        resume(shared);
        assertThat(providers()).containsExactly(SHARED_PROVIDER);
    }


    @Test
    @DisplayName("원래 실행의 토큰이 만료됐으면 사람이 없는 이어 하기도 공용으로 바꾸지 않고 그 구독으로 보내 토큰 오류를 받는다")
    void expiredTokenIsStillSentToSubscription() {
        AgentExecution personal = execution(Account.PERSONAL, null);
        chooseOther(Account.PERSONAL);
        credentialStore.put(member.id(), ProviderCredential.saved(
            CATEGORY, 1L, "sealed", "sk-a", Instant.now(clock).minus(Duration.ofDays(366)), "r2"));

        resume(personal);

        assertThat(providers()).containsExactly(PROVIDER);
    }


    private void resume(AgentExecution origin) {
        chat.runContinuation(member, conversation.id(), null, "이어서 한다", origin.id(), event -> {
        });
    }


    private Set<DeliveryItemRef> deliver() {
        Set<DeliveryItemRef> deferred = new LinkedHashSet<>();
        TurnHandle handle = turns.open(member.id(), conversation.id());
        try {
            chat.runDelegationResults(member, conversation.id(), handle, event -> {
            }, deferred::addAll);
        } finally {
            turns.close(handle);
        }
        return deferred;
    }


    private void offer(String key, AgentExecution origin) {
        testResults.offer(conversation.id(), new AutoTurnResult(key, key + " 알림", key + " 본문").following(origin.id()));
    }


    private void answer(ChatMessage card, String text) {
        List<ChatEvent> events = new ArrayList<>();
        chat.stream(member, conversation.id(), text, null, List.of(), null, null, PlanEdit.NONE, TextSource.PERSON, null,
            card == null ? null : card.id(), events::add);
        assertThat(events).extracting(ChatEvent::type).contains("done");
    }


    private PendingMessages card(
        PendingMessages queue, String text, AgentExecution origin) {
        return queue.append(text, clock.instant(), null, null, PlanEdit.NONE, TextSource.CARD, origin.id(), false, Followed.of(origin.id()));
    }


    /** 대화와 사용자 기본이 원래 실행과 다른 계정을 고르게 한다. */
    private void chooseOther(Account account) {
        chat.chooseModelTier(member, conversation.id(), ModelSelectionMode.TIER, ModelTier.MEDIUM, account == Account.SHARED ? CATEGORY : "");
    }


    private static Account other(Account account) {
        return account == Account.SHARED ? Account.PERSONAL : Account.SHARED;
    }


    private AgentExecution execution(Account account, AgentExecution parent) {
        AgentExecution.Builder builder = AgentExecution.builder().userId(member.id()).conversationId(conversation.id()).agentId(agent.id())
            .profileName(agent.code()).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.SUCCEEDED).startedAt(clock.instant())
            .provider(account.provider).modelTier(ModelTier.MEDIUM.name());
        if (parent != null) {
            builder.parentExecutionId(parent.id()).rootExecutionId(parent.treeRootId()).delegationKey(UUID.randomUUID().toString());
        }
        AgentExecution execution = builder.build();
        execution.recordOutput("맡은 결과");
        AgentExecution saved = executions.save(execution);
        jdbc.update("UPDATE agent_execution SET quota_scope = ? WHERE id = ?", account.scope.name(), saved.id());
        return saved;
    }


    private Long lastDelivery() {
        return jdbc.queryForObject("SELECT MAX(id) FROM result_delivery WHERE conversation_id = ?", Long.class, conversation.id());
    }


    private List<String> providers() {
        return stub().received().stream().map(HermesRunCommand::provider).toList();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
