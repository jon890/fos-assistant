package com.bifos.assistant.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.admin.agent.application.AgentAdminService;
import com.bifos.assistant.admin.agent.application.dto.AgentUpdateCommand;
import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.application.dto.ManagedAgent;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.PersonalModelsChanged;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.people.application.port.UserPurgeParticipant;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.application.AgentCredentialLocks;
import com.bifos.assistant.subscription.application.ProviderCredentialReflector;
import com.bifos.assistant.subscription.application.ProviderCredentialStore;
import com.bifos.assistant.subscription.config.SubscriptionProperties;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.infra.ProviderCredentialRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.CapturedLogs;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 개인 구독 토큰을 에이전트 profile 에 쓰고 지우는 반영과 맞추기 주기를 본다(Claude 구독 설계 「토큰 반영」, 스펙 REQ4, REQ11, REQ12, REQ13).
 *
 * <p>대시보드 plugin 은 대역이고, 사용자, 에이전트, 실행 기록, 토큰 항목, 암호화는 실제 빈이다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ProviderCredentialReflectorTest {

    private static final String PROVIDER = "personal-sub";
    private static final String TOKEN = "sk-ant-oat01-" + "ReflectorSyntheticTokenOnly_abc";
    private static final Instant NOW = Instant.parse("2026-12-03T01:00:00Z");
    private static final ModelProviderCredentialWrite WRITTEN = new ModelProviderCredentialWrite(true, false, null);

    @Autowired
    ModelSettingStore modelSettings;

    @Autowired
    ProviderCredentialStore store;

    @Autowired
    ProviderCredentialRepository credentialRows;

    @Autowired
    HermesModelProviderCredentialClient profiles;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ModelOptionsService modelOptions;

    @Autowired
    OwnedTextCipher cipher;

    @Autowired
    AgentCredentialLocks locks;

    @Autowired
    BackgroundTasks backgroundTasks;

    @Autowired
    AppUserRepository users;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    List<UserPurgeParticipant> purgeParticipants;

    @Autowired
    AgentLifecycleService lifecycle;

    @Autowired
    AgentAdminService administration;

    @Autowired
    ModelExecutionStart modelExecutionStart;

    @Autowired
    ModelProviderDeclarations declarations;

    private ProviderCredentialReflector reflector;
    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> agentIds = new ArrayList<>();
    private final List<Long> executionIds = new ArrayList<>();
    private Long owner;
    private Agent first;
    private Agent second;
    private Agent shared;
    private Agent someoneElses;


    @BeforeEach
    void setUp() {
        reset(profiles);
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString())).thenReturn(WRITTEN);
        declare(true);
        reflector = new ProviderCredentialReflector(store, credentialRows, declarations, profiles, agents, executions,
            modelOptions, cipher, locks, backgroundTasks, new SubscriptionProperties(false), users, modelSettings);
        owner = user();
        Long other = user();
        first = agent(owner, AgentVisibility.PRIVATE);
        second = agent(owner, AgentVisibility.PRIVATE);
        shared = agent(owner, AgentVisibility.GROUP);
        someoneElses = agent(other, AgentVisibility.PRIVATE);
    }


    @AfterEach
    void tearDown() {
        executionIds.forEach(executions::deleteById);
        agentIds.forEach(agents::deleteById);
        userIds.forEach(users::deleteById);
    }


    @Test
    @DisplayName("넣은 토큰은 주인의 비공개 에이전트에만 원문으로 쓰이고, 공개 에이전트와 다른 사용자의 에이전트에는 지우기만 간다")
    void writesOnlyToOwnersPrivateAgents(CapturedOutput output) {
        saveToken(owner);

        reflector.reconcileAll();

        String revision = store.read(owner).find(PROVIDER).orElseThrow().revision();
        verify(profiles).putCredential(first.hermesProfile(), PROVIDER, TOKEN, revision);
        verify(profiles).putCredential(second.hermesProfile(), PROVIDER, TOKEN, revision);
        verify(profiles, never()).putCredential(shared.hermesProfile(), PROVIDER, TOKEN, revision);
        verify(profiles).deleteCredential(shared.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(someoneElses.hermesProfile(), PROVIDER);
        verify(profiles, never()).deleteCredential(first.hermesProfile(), PROVIDER);
        assertThat(output.getAll()).doesNotContain(TOKEN.substring(13));
    }


    @Test
    @DisplayName("새 plugin 의 선언이면 관리자가 단계를 저장한 뒤 토큰과 함께 단계의 모델을 다시 보내고, 토큰이 없는 사용자의 profile 은 건드리지 않는다")
    void sendsTierModelsAfterAdminSaves() throws Exception {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            PROVIDER, "개인 구독", "개인 구독 이름", "personal-sub-provider", List.of(), List.of(), true, null, null, List.of(),
            new ModelProviderDeclaration.ModelCatalog(true, "1.0.0", null, null));
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString(), anyList())).thenReturn(WRITTEN);
        saveToken(owner);
        String revision = store.read(owner).find(PROVIDER).orElseThrow().revision();
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(0, new ModelSetting.Stop(ModelTier.INSTANT, null, "model-a", null));
        tiers.set(1, new ModelSetting.Stop(ModelTier.MEDIUM, null, "model-b", "low"));
        tiers.set(2, new ModelSetting.Stop(ModelTier.HIGH, null, "model-a", "high"));
        ModelSetting before = modelSettings.read(1L);
        List<Runnable> started = new ArrayList<>();
        BackgroundTasks captured = mock(BackgroundTasks.class);
        when(captured.start(anyString(), any())).thenAnswer(call -> {
            started.add(call.getArgument(1));
            return null;
        });
        ProviderCredentialReflector listening = new ProviderCredentialReflector(store, credentialRows, declarations, profiles, agents,
            executions, modelOptions, cipher, locks, captured, new SubscriptionProperties(false), users, modelSettings);
        try {
            modelSettings.update(1L, current -> current.withPersonal(PROVIDER, new ModelSetting.PersonalCategory(true, tiers)));

            listening.onPersonalModelsChanged(new PersonalModelsChanged(1L));
            started.forEach(Runnable::run);

            verify(profiles).putCredential(first.hermesProfile(), PROVIDER, TOKEN, revision, List.of("model-a", "model-b"));
            verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
            verify(profiles, never()).deleteCredential(someoneElses.hermesProfile(), PROVIDER);
        } finally {
            modelSettings.update(1L, current -> before);
        }
    }


    @Test
    @DisplayName("지운 토큰은 도는 실행이 있는 에이전트에서 지우기를 미루고 항목을 남기며, 실행이 끝난 뒤 지우고 항목을 지운다")
    void removalWaitsForRunningExecution() {
        saveToken(owner);
        AgentExecution running = execution(first, ExecutionStatus.RUNNING);
        store.markRemoving(owner, PROVIDER);

        reflector.reflectOwner(owner);

        verify(profiles, never()).deleteCredential(first.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(second.hermesProfile(), PROVIDER);
        verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
        ProviderCredential removing = store.read(owner).find(PROVIDER).orElseThrow();
        assertThat(removing.state()).isEqualTo(CredentialState.REMOVING);
        assertThat(removing.sealed()).isNull();

        executions.deleteById(running.id());
        executionIds.remove(running.id());
        execution(first, ExecutionStatus.SUCCEEDED);
        reflector.reconcileAll();

        verify(profiles).deleteCredential(first.hermesProfile(), PROVIDER);
        assertThat(store.read(owner).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("사용자와 관리자 경로 모두 도는 실행이 있으면 공개 전환을 거절한다")
    void rejectsAccessChangesWhileRunning() {
        saveToken(owner);
        execution(first, ExecutionStatus.RUNNING);
        AgentUpdateCommand publish = new AgentUpdateCommand(true, AgentVisibility.GROUP, null, null, null);

        for (Runnable change : List.<Runnable>of(
            () -> lifecycle.changeVisibility(userOf(owner), first.code(), AgentVisibility.GROUP),
            () -> administration.update(first.code(), publish))) {
            assertThatThrownBy(change::run)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException)ex).code()).isEqualTo(ErrorCode.AGENT_BUSY));
        }
        verify(profiles, never()).deleteCredential(first.hermesProfile(), PROVIDER);
        assertThat(agents.findById(first.id()).orElseThrow().visibility()).isEqualTo(AgentVisibility.PRIVATE);
    }


    @Test
    @DisplayName("공개 전환과 수동 등록 에이전트 삭제는 사본을 트랜잭션 밖에서 먼저 지운다")
    void clearsCopiesBeforeAccessChangesAndUnmanagedDeletion() {
        saveToken(owner);
        for (Agent original : List.of(first, second, someoneElses)) {
            doAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                Agent current = agents.findById(original.id()).orElseThrow();
                assertThat(current.visibility()).isEqualTo(AgentVisibility.PRIVATE);
                assertThat(current.ownerUserId()).isEqualTo(original.ownerUserId());
                assertThat(current.isDeleted()).isFalse();
                return null;
            }).when(profiles).deleteCredential(original.hermesProfile(), PROVIDER);
        }
        saveToken(someoneElses.ownerUserId());

        Agent published = lifecycle.changeVisibility(userOf(owner), first.code(), AgentVisibility.GROUP);
        ManagedAgent publishedByAdmin = administration.update(
            second.code(), new AgentUpdateCommand(true, AgentVisibility.GROUP, null, null, null));
        lifecycle.delete(userOf(someoneElses.ownerUserId()), someoneElses.code());

        assertThat(published.visibility()).isEqualTo(AgentVisibility.GROUP);
        assertThat(publishedByAdmin.visibility()).isEqualTo(AgentVisibility.GROUP.name());
        assertThat(agents.findById(someoneElses.id()).orElseThrow().isDeleted()).isTrue();
        verify(profiles).deleteCredential(first.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(second.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(someoneElses.hermesProfile(), PROVIDER);
    }


    @Test
    @DisplayName("새 비공개 에이전트는 커밋을 마친 행과 지금 토큰으로 사본을 만든다")
    void writesCredentialAfterPrivateCreationCommits() throws InterruptedException {
        saveToken(owner);
        String revision = store.read(owner).find(PROVIDER).orElseThrow().revision();
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(agents.findByHermesProfileAndDeletedAtIsNull(call.getArgument(0))).isPresent();
            return WRITTEN;
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());

        Agent created = lifecycle.create(userOf(owner), "개인 구독 비서", AgentVisibility.PRIVATE);
        agentIds.add(0, created.id());
        ((TrackingBackgroundTasks)backgroundTasks).awaitIdle(Duration.ofSeconds(10));

        verify(profiles).putCredential(created.hermesProfile(), PROVIDER, TOKEN, revision);
        verify(profiles, never()).putCredential(first.hermesProfile(), PROVIDER, TOKEN, revision);
    }


    @Test
    @DisplayName("비공개일 때 읽어 둔 에이전트라도 시작 전에 공개됐으면 잠금 안에서 읽은 자격으로 공용 실행 줄을 시작한다")
    void checksCurrentVisibilityInsideTheExecutionStartLock() {
        saveToken(owner);
        CurrentUser user = userOf(owner);
        ResolvedModelTier personal = new ResolvedModelTier(
            ModelChoice.of("personal-sub-provider", "m1", null), ModelTier.MEDIUM, PROVIDER);
        ResolvedModelTier sharedModel = new ResolvedModelTier(ModelChoice.defaults(), null);
        // 요청이 비공개일 때 에이전트를 읽었고, 실행을 시작하기 전에 공개됐다.
        lifecycle.changeVisibility(user, first.code(), AgentVisibility.GROUP);

        var started = modelExecutionStart.start(user, first, agent -> {
            if (agent.visibility() == AgentVisibility.GROUP) {
                return sharedModel;
            }
            return personal;
        }, (agent, model) -> {
            assertThat(agent.visibility()).isEqualTo(AgentVisibility.GROUP);
            assertThat(model).isEqualTo(sharedModel);
            return execution(agent, ExecutionStatus.RUNNING);
        });

        assertThat(started.model()).isEqualTo(sharedModel);
        verify(profiles).deleteCredential(first.hermesProfile(), PROVIDER);
    }


    private CurrentUser userOf(Long id) {
        AppUser user = users.findById(id).orElseThrow();
        return new CurrentUser(id, user.email(), "구독", 1L, UserRole.MEMBER);
    }


    @Test
    @DisplayName("개인 구독 실행 줄이 먼저 생기면 이어 들어온 공개 전환은 토큰을 지우지 않고 거절한다")
    void refusesPublicationAfterPersonalExecutionStarts() {
        saveToken(owner);
        CurrentUser user = userOf(owner);
        ResolvedModelTier personal = new ResolvedModelTier(
            ModelChoice.of("personal-sub-provider", "m1", null), ModelTier.MEDIUM, PROVIDER);

        var started = modelExecutionStart.start(user, first, agent -> personal, (agent, model) -> {
            AgentExecution running = execution(agent, ExecutionStatus.RUNNING);
            assertThatThrownBy(() -> lifecycle.changeVisibility(user, agent.code(), AgentVisibility.GROUP))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException)ex).code()).isEqualTo(ErrorCode.AGENT_BUSY));
            return running;
        });

        assertThat(started.execution().status()).isEqualTo(ExecutionStatus.RUNNING);
        verify(profiles, never()).deleteCredential(first.hermesProfile(), PROVIDER);
        assertThat(agents.findById(first.id()).orElseThrow().visibility()).isEqualTo(AgentVisibility.PRIVATE);
    }


    @Test
    @DisplayName("지우는 중에 새 토큰을 넣으면 그 항목은 입력됨으로 돌아가 지우지 않고 다시 쓴다")
    void newTokenDuringRemovalIsKept() {
        saveToken(owner);
        execution(first, ExecutionStatus.RUNNING);
        store.markRemoving(owner, PROVIDER);
        reflector.reflectOwner(owner);
        saveToken(owner);
        clearInvocations(profiles);

        reflector.reconcileAll();

        ProviderCredential current = store.read(owner).find(PROVIDER).orElseThrow();
        assertThat(current.state()).isEqualTo(CredentialState.ACTIVE);
        verify(profiles).putCredential(first.hermesProfile(), PROVIDER, TOKEN, current.revision());
        verify(profiles, never()).deleteCredential(first.hermesProfile(), PROVIDER);
    }


    @Test
    @DisplayName("한 profile 에서 지우기가 실패하면 항목을 남기고 다음 주기에 다시 한다")
    void failedDeleteKeepsRemovingItem() {
        saveToken(owner);
        store.markRemoving(owner, PROVIDER);
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down")).when(profiles).deleteCredential(second.hermesProfile(), PROVIDER);

        reflector.reconcileAll();

        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.REMOVING);
        reset(profiles);
        reflector.reconcileAll();
        assertThat(store.read(owner).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("대시보드 plugin 이 거절하면 에이전트와 provider, 오류 코드만 경고로 남긴다")
    void rejectedWriteIsLoggedAsWarningWithoutMessage() {
        saveToken(owner);
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "secret-bearing message"))
            .when(profiles).putCredential(first.hermesProfile(), PROVIDER, TOKEN, store.read(owner).find(PROVIDER).orElseThrow().revision());

        try (var logs = CapturedLogs.of(ProviderCredentialReflector.class)) {
            reflector.reconcileAll();

            assertThat(logs.messages(Level.WARN))
                .anySatisfy(message -> assertThat(message)
                    .contains("agent=" + first.id(), "provider=" + PROVIDER, "code=" + ErrorCode.HERMES_UNAVAILABLE));
            assertThat(logs.messages(Level.WARN)).noneMatch(message -> message.contains("secret-bearing") || message.contains(TOKEN));
        }
    }


    @Test
    @DisplayName("맞추기 도중 새 토큰을 넣었다 다시 지우면 옛 번호의 지우기 결과로 새 항목을 마무리하지 않는다")
    void staleDeleteResultDoesNotFinishNewRemoval() {
        saveToken(owner);
        store.markRemoving(owner, PROVIDER);
        doAnswer(invocation -> {
            saveToken(owner);
            store.markRemoving(owner, PROVIDER);
            return null;
        }).when(profiles).deleteCredential(second.hermesProfile(), PROVIDER);

        reflector.reflectOwner(owner);

        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.REMOVING);
        reset(profiles);
        reflector.reflectOwner(owner);
        assertThat(store.read(owner).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("선언이 사라진 provider 의 지우는 중 항목도 주인의 에이전트에서 사본을 지운 뒤 항목을 지운다")
    void removalFinishesAfterDeclarationIsGone() {
        saveToken(owner);
        store.markRemoving(owner, PROVIDER);
        when(declarations.current()).thenReturn(Optional.of(List.of()));

        reflector.reconcileAll();

        verify(profiles).deleteCredential(first.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(shared.hermesProfile(), PROVIDER);
        verify(profiles, never()).deleteCredential(someoneElses.hermesProfile(), PROVIDER);
        verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
        assertThat(store.read(owner).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("대시보드 plugin 이 쓰기를 거절하면 그 profile 에서는 도는 실행이 없을 때 지운다")
    void refusedWriteDeletes() {
        saveToken(owner);
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new ModelProviderCredentialWrite(false, true, "PROVIDER_READS_TOKEN"));

        reflector.reflectOwner(owner);

        verify(profiles).deleteCredential(first.hermesProfile(), PROVIDER);
        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.ACTIVE);
    }


    @Test
    @DisplayName("선언을 한 번도 읽지 못했으면 아무것도 보내지 않고, 플러그인 원본이 없는 선언에는 쓰지 않는다")
    void unreadableOrUninstallableDeclarations() {
        saveToken(owner);
        when(declarations.current()).thenReturn(Optional.empty());
        reflector.reconcileAll();
        verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
        verify(profiles, never()).deleteCredential(anyString(), anyString());

        declare(false);
        reflector.reflectOwner(owner);
        verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("사용자 정리는 그 사용자의 에이전트 profile 마다 사본을 지운 뒤 칸을 비우고, 지우지 못하면 칸을 남긴다")
    void purgeDeletesProfileCopies() {
        saveToken(owner);
        UserPurgeParticipant participant = purgeParticipants.stream()
            .filter(it -> it.getClass().getSimpleName().startsWith("ProviderCredentialUserPurge"))
            .findFirst()
            .orElseThrow();
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down")).when(profiles).deleteCredential(second.hermesProfile(), PROVIDER);

        assertThatThrownBy(
            () -> transactions.executeWithoutResult(status -> participant.purgeUser(owner)))
                .isInstanceOf(ApiException.class);
        assertThat(store.read(owner).find(PROVIDER)).isPresent();

        reset(profiles);
        transactions.executeWithoutResult(status -> participant.purgeUser(owner));

        verify(profiles).deleteCredential(first.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(second.hermesProfile(), PROVIDER);
        verify(profiles).deleteCredential(shared.hermesProfile(), PROVIDER);
        assertThat(store.read(owner).isEmpty()).isTrue();
    }


    @Test
    @DisplayName("두 사용자가 함께 저장해도 서로 다른 에이전트를 네 개까지만 한꺼번에 쓰고, 모두 쓴 뒤에 끝난다")
    void writesDifferentAgentsTogetherUpToTheLimit() throws Exception {
        Long other = someoneElses.ownerUserId();
        for (int added = 0; added < 2; added++) {
            agent(owner, AgentVisibility.PRIVATE);
        }
        for (int added = 0; added < 3; added++) {
            agent(other, AgentVisibility.PRIVATE);
        }
        saveToken(owner);
        saveToken(other);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        List<String> written = Collections.synchronizedList(new ArrayList<>());
        // 넷이 함께 들어와야 풀린다. 차례로 쓰면 시간이 다 돼 쓰기가 실패한다.
        CyclicBarrier four = new CyclicBarrier(4);
        doAnswer(call -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                four.await(10, TimeUnit.SECONDS);
                // 상한이 없으면 나머지 넷이 이 사이에 들어온다.
                Thread.sleep(100);
                written.add(call.getArgument(0));
                return WRITTEN;
            } finally {
                running.decrementAndGet();
            }
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());

        Thread mine = backgroundTasks.start("test-save-owner", () -> reflector.reflectOwner(owner));
        Thread theirs = backgroundTasks.start("test-save-other", () -> reflector.reflectOwner(other));
        mine.join();
        theirs.join();

        assertThat(most).hasValue(4);
        assertThat(written).hasSize(8).doesNotHaveDuplicates().doesNotContain(shared.hermesProfile());
    }


    @Test
    @DisplayName("한 profile 의 쓰기가 실패해도 나머지에는 쓰고 토큰은 입력됨으로 남으며, 다음 맞추기가 실패한 profile 에 다시 쓴다")
    void failedWriteDoesNotStopOthersAndIsRetried() {
        saveToken(owner);
        String revision = store.read(owner).find(PROVIDER).orElseThrow().revision();
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"))
            .when(profiles).putCredential(first.hermesProfile(), PROVIDER, TOKEN, revision);

        reflector.reflectOwner(owner);

        verify(profiles).putCredential(second.hermesProfile(), PROVIDER, TOKEN, revision);
        assertThat(reflector.appliedRevision(first.id(), PROVIDER)).isNull();
        assertThat(reflector.appliedRevision(second.id(), PROVIDER)).isEqualTo(revision);
        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.ACTIVE);

        doReturn(WRITTEN).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());
        reflector.reconcileAll();
        assertThat(reflector.appliedRevision(first.id(), PROVIDER)).isEqualTo(revision);
    }


    @Test
    @DisplayName("토큰 지우기는 항목을 못 쓰게 바꾸고, profile 사본을 모두 지우고, 마지막에 항목을 지우는 차례를 지킨다")
    void removalKeepsItsOrder() {
        saveToken(owner);
        List<CredentialState> seen = Collections.synchronizedList(new ArrayList<>());
        doAnswer(call -> {
            ProviderCredential item = store.read(owner).find(PROVIDER).orElseThrow();
            assertThat(item.sealed()).isNull();
            seen.add(item.state());
            return null;
        }).when(profiles).deleteCredential(anyString(), anyString());

        store.markRemoving(owner, PROVIDER);
        reflector.reflectOwner(owner);

        assertThat(seen).containsExactly(CredentialState.REMOVING, CredentialState.REMOVING, CredentialState.REMOVING);
        assertThat(store.read(owner).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("저장이 profile 에 쓰는 도중 토큰을 지우면 마지막에 한 지우기가 남아 모든 사본과 항목이 사라진다")
    void removalDuringSaveWins() throws Exception {
        Map<String, String> copies = profileCopies();
        CountDownLatch writingFirst = new CountDownLatch(1);
        CountDownLatch secondWritten = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch firstDeleted = new CountDownLatch(1);
        CountDownLatch secondDeleted = new CountDownLatch(1);
        saveToken(owner);
        doAnswer(call -> {
            if (first.hermesProfile().equals(call.getArgument(0))) {
                writingFirst.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            copies.put(call.getArgument(0), call.getArgument(3));
            if (second.hermesProfile().equals(call.getArgument(0))) {
                secondWritten.countDown();
            }
            return WRITTEN;
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());
        doAnswer(call -> {
            copies.remove(call.<String>getArgument(0));
            countDown(call.getArgument(0), firstDeleted, secondDeleted);
            return null;
        }).when(profiles).deleteCredential(anyString(), anyString());

        Thread save = backgroundTasks.start("test-save", () -> reflector.reflectOwner(owner));
        assertThat(writingFirst.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(secondWritten.await(10, TimeUnit.SECONDS)).isTrue();
        store.markRemoving(owner, PROVIDER);
        Thread removal = backgroundTasks.start("test-remove", () -> reflector.reflectOwner(owner));
        // 지우기가 둘째까지 왔어도, 첫째는 앞선 쓰기가 끝날 때까지 기다린다.
        assertThat(secondDeleted.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(firstDeleted.await(300, TimeUnit.MILLISECONDS)).isFalse();
        release.countDown();
        save.join();
        removal.join();

        assertThat(copies).isEmpty();
        assertThat(store.read(owner).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("지우기가 profile 사본을 지우는 도중 새 토큰을 저장하면 마지막에 저장한 토큰이 남는다")
    void saveDuringRemovalWins() throws Exception {
        Map<String, String> copies = profileCopies();
        saveToken(owner);
        reflector.reflectOwner(owner);
        assertThat(copies).containsOnlyKeys(first.hermesProfile(), second.hermesProfile());
        CountDownLatch deletingFirst = new CountDownLatch(1);
        CountDownLatch secondDeleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch firstWritten = new CountDownLatch(1);
        CountDownLatch secondWritten = new CountDownLatch(1);
        doAnswer(call -> {
            if (first.hermesProfile().equals(call.getArgument(0))) {
                deletingFirst.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            copies.remove(call.<String>getArgument(0));
            if (second.hermesProfile().equals(call.getArgument(0))) {
                secondDeleted.countDown();
            }
            return null;
        }).when(profiles).deleteCredential(anyString(), anyString());
        doAnswer(call -> {
            copies.put(call.getArgument(0), call.getArgument(3));
            countDown(call.getArgument(0), firstWritten, secondWritten);
            return WRITTEN;
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());

        store.markRemoving(owner, PROVIDER);
        Thread removal = backgroundTasks.start("test-remove", () -> reflector.reflectOwner(owner));
        assertThat(deletingFirst.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(secondDeleted.await(10, TimeUnit.SECONDS)).isTrue();
        saveToken(owner);
        String latest = store.read(owner).find(PROVIDER).orElseThrow().revision();
        Thread save = backgroundTasks.start("test-save", () -> reflector.reflectOwner(owner));
        // 저장이 둘째까지 왔어도, 첫째는 앞선 지우기가 끝날 때까지 기다린다.
        assertThat(secondWritten.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(firstWritten.await(300, TimeUnit.MILLISECONDS)).isFalse();
        release.countDown();
        removal.join();
        save.join();

        ProviderCredential current = store.read(owner).find(PROVIDER).orElseThrow();
        assertThat(current.state()).isEqualTo(CredentialState.ACTIVE);
        assertThat(current.revision()).isEqualTo(latest);
        assertThat(copies).containsOnly(Map.entry(first.hermesProfile(), latest), Map.entry(second.hermesProfile(), latest));
    }


    private void countDown(String profile, CountDownLatch forFirst, CountDownLatch forSecond) {
        if (first.hermesProfile().equals(profile)) {
            forFirst.countDown();
        } else if (second.hermesProfile().equals(profile)) {
            forSecond.countDown();
        }
    }


    /** 대시보드 plugin 대역이 profile 마다 들고 있는 토큰 번호다. 쓰면 바꾸고 지우면 뺀다. */
    private Map<String, String> profileCopies() {
        Map<String, String> copies = new ConcurrentHashMap<>();
        doAnswer(call -> {
            copies.put(call.getArgument(0), call.getArgument(3));
            return WRITTEN;
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());
        doAnswer(call -> copies.remove(call.<String>getArgument(0))).when(profiles).deleteCredential(anyString(), anyString());
        return copies;
    }


    private void declare(boolean installable) {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            PROVIDER, "개인 구독", "개인 구독 이름", "personal-sub-provider",
            List.of(new ModelProviderDeclaration.Model("m1", "M1", List.of("low"))),
            List.of(), installable,
            new ModelProviderDeclaration.Credential("^sk-ant-oat01-[A-Za-z0-9_-]{20,}$", 365, 30, "만드는 방법", List.of()));
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        doReturn(Optional.of(declaration)).when(declarations).find(PROVIDER);
    }


    private void saveToken(Long userId) {
        SealedText sealed = cipher.seal(KeyOwner.user(userId), "app_user.provider_credentials:" + userId + ":" + PROVIDER, TOKEN)
            .orElseThrow();
        store.put(userId, ProviderCredential.saved(PROVIDER, sealed.keyId(), sealed.content(), "sk-a", NOW, UUID.randomUUID().toString()));
    }


    private Long user() {
        Long id = users.save(AppUser.of("reflect-" + UUID.randomUUID() + "@example.com", "반영", 1L, UserRole.MEMBER)).id();
        userIds.add(id);
        return id;
    }


    private Agent agent(Long ownerId, AgentVisibility visibility) {
        String code = "sub-" + UUID.randomUUID().toString().substring(0, 8);
        Agent saved = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, visibility, ownerId));
        agentIds.add(0, saved.id());
        return saved;
    }


    private AgentExecution execution(Agent agent, ExecutionStatus status) {
        AgentExecution.Builder builder = AgentExecution.builder()
            .userId(agent.ownerUserId())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .model("example-model")
            .status(status);
        AgentExecution saved = executions.save(
            (status == ExecutionStatus.RUNNING ? builder.startedAt(NOW) : builder.timing(NOW, NOW)).build());
        executionIds.add(0, saved.id());
        return saved;
    }
}
