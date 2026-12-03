package com.bifos.assistant.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.people.application.port.UserPurgeParticipant;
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
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

    private final ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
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
            modelOptions, cipher, locks, backgroundTasks, new SubscriptionProperties(false));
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


    private void declare(boolean installable) {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            PROVIDER, "개인 구독", "개인 구독 이름", "personal-sub-provider",
            List.of(new ModelProviderDeclaration.Model("m1", "M1", List.of("low"))),
            List.of(), installable,
            new ModelProviderDeclaration.Credential("^sk-ant-oat01-[A-Za-z0-9_-]{20,}$", 365, 30, "만드는 방법", List.of()));
        when(declarations.current()).thenReturn(Optional.of(List.of(declaration)));
        when(declarations.find(PROVIDER)).thenReturn(Optional.of(declaration));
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
