package com.bifos.assistant.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures.UnavailableOutcome;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.subscription.application.service.ProviderCredentialReflector;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 개인 구독 실행이 인증 실패나 쓸 수 없음으로 끝난 뒤의 토큰 상태와 알림을 본다(Claude 구독 설계 「실패 분류」, 「인증 실패를 거절로 보는 조건」, 스펙
 * REQ7, REQ8).
 *
 * <p>대시보드 plugin 은 대역이고, 반영기, 토큰 항목, 알림, 암호화는 실제 빈이다. 겹친 저장은 대역의 쓰기 답 안에서 새 토큰을 저장해 재현한다(rule-59).
 */
@BackendIntegrationTest
class ProviderCredentialFailuresTest {

    private static final String PROVIDER = "personal-sub";
    private static final String TOKEN = "sk-ant-oat01-" + "FailuresSyntheticTokenOnly_abcd";
    private static final Instant NOW = Instant.parse("2026-12-04T01:00:00Z");
    private static final ModelProviderCredentialWrite CHANGED = new ModelProviderCredentialWrite(true, false, null);
    private static final ModelProviderCredentialWrite SAME = new ModelProviderCredentialWrite(false, false, null);

    @Autowired
    NotificationRepository notificationRows;

    @Autowired
    PersonalCredentialFailures failures;

    @Autowired
    ProviderCredentialReflector reflector;

    @Autowired
    ProviderCredentialStore store;

    @Autowired
    HermesModelProviderCredentialClient profiles;

    @Autowired
    ModelProviderDeclarations declarations;

    @Autowired
    ModelExecutionStart modelExecutionStart;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AppUserRepository users;

    @Autowired
    OwnedTextCipher cipher;

    @Autowired
    JdbcTemplate jdbc;

    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> agentIds = new ArrayList<>();
    private final List<Long> executionIds = new ArrayList<>();
    private Long owner;
    private Long admin;
    private Agent first;
    private Agent second;


    @BeforeEach
    void setUp() {
        reset(profiles);
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString())).thenReturn(CHANGED);
        declare(true);
        owner = user(UserRole.MEMBER);
        admin = user(UserRole.ADMIN);
        first = agent(owner, AgentVisibility.PRIVATE);
        second = agent(owner, AgentVisibility.PRIVATE);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (?, ?)", owner, admin);
        executionIds.forEach(executions::deleteById);
        agentIds.forEach(agents::deleteById);
        userIds.forEach(users::deleteById);
    }


    @Test
    @DisplayName("반영기는 거절이 아닌 쓰기 답에서 번호를 적고 지우기가 성공하면 뺀다")
    void reflectorRemembersAppliedRevision() {
        String revision = saveAndReflect();

        assertThat(reflector.appliedRevision(first.id(), PROVIDER)).isEqualTo(revision);
        store.markRemoving(owner, PROVIDER);
        reflector.reflectOwner(owner);

        assertThat(reflector.appliedRevision(first.id(), PROVIDER)).isNull();
    }


    @Test
    @DisplayName("개인 구독 실행은 잠금 안에서 반영 확인 번호를 들고 시작하고 공용 범주 실행은 들지 않는다")
    void executionStartCarriesAppliedRevision() {
        String revision = saveAndReflect();
        CurrentUser user = currentUser(owner);
        ResolvedModelTier personal = new ResolvedModelTier(ModelChoice.of("personal-sub-provider", "m1", null), ModelTier.MEDIUM, PROVIDER);
        ResolvedModelTier sharedTier = new ResolvedModelTier(ModelChoice.of("shared-provider", "m", null), ModelTier.MEDIUM);

        assertThat(modelExecutionStart.start(user, first, StartKind.NEW_REQUEST, agent -> personal, (agent, model, scope) -> "run").appliedRevision()).isEqualTo(revision);
        assertThat(modelExecutionStart.start(user, first, StartKind.NEW_REQUEST, agent -> sharedTier, (agent, model, scope) -> "run").appliedRevision()).isNull();
    }


    @Test
    @DisplayName("시작 번호가 지금 항목과 같고 다시 쓰기가 같은 값을 확인하면 거절됨과 알림 하나를 남기고, 이어진 실패는 알림을 더하지 않는다")
    void sameRevisionUnchangedMarksRejectedOnce() {
        String revision = saveAndReflect();
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString())).thenReturn(SAME);

        failures.authFailed(first.id(), PROVIDER, revision);
        failures.authFailed(first.id(), PROVIDER, revision);
        failures.authFailed(second.id(), PROVIDER, revision);

        ProviderCredential item = store.read(owner).find(PROVIDER).orElseThrow();
        assertThat(item.state()).isEqualTo(CredentialState.REJECTED);
        assertThat(item.rejectedNoticeAt()).isNotNull();
        assertThat(notifications(owner, NotificationKind.SUBSCRIPTION_TOKEN_REJECTED)).isEqualTo(1);
        verify(profiles, never()).deleteCredential(anyString(), anyString());

        String renewed = saveToken();
        ProviderCredential active = store.read(owner).find(PROVIDER).orElseThrow();
        assertThat(active.state()).isEqualTo(CredentialState.ACTIVE);
        assertThat(active.revision()).isEqualTo(renewed);
        assertThat(active.rejectedNoticeAt()).isNull();
    }


    @Test
    @DisplayName("다시 띄워 번호가 비었거나, 새 값이 데이터베이스에만 커밋된 동안 옛 번호로 시작한 실행의 인증 실패는 거절이 아니다")
    void missingOrOldRevisionIsNotRejection() {
        String old = saveAndReflect();
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString())).thenReturn(SAME);

        failures.authFailed(first.id(), PROVIDER, null);
        saveToken();
        failures.authFailed(first.id(), PROVIDER, old);

        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.ACTIVE);
        assertThat(notifications(owner, NotificationKind.SUBSCRIPTION_TOKEN_REJECTED)).isZero();
    }


    @Test
    @DisplayName("다시 쓰기가 profile 의 값을 고쳐 썼으면 줄이 어긋났던 것이라 거절이 아니다")
    void rewrittenProfileIsNotRejection() {
        String revision = saveAndReflect();

        failures.authFailed(first.id(), PROVIDER, revision);

        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.ACTIVE);
        assertThat(notifications(owner, NotificationKind.SUBSCRIPTION_TOKEN_REJECTED)).isZero();
    }


    @Test
    @DisplayName("조건을 확인한 뒤 사용자 행을 잠그기 전에 새 토큰이 저장되면 거절을 쓰지 않는다")
    void newTokenSavedDuringCheckIsNotRejected() {
        String revision = saveAndReflect();
        doAnswer(invocation -> {
            saveToken();
            return SAME;
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());

        failures.authFailed(first.id(), PROVIDER, revision);

        ProviderCredential item = store.read(owner).find(PROVIDER).orElseThrow();
        assertThat(item.state()).isEqualTo(CredentialState.ACTIVE);
        assertThat(item.revision()).isNotEqualTo(revision);
        assertThat(notifications(owner, NotificationKind.SUBSCRIPTION_TOKEN_REJECTED)).isZero();
    }


    @Test
    @DisplayName("같은 에이전트에 다른 실행이 도는 동안의 인증 실패도 토큰 사본을 지우지 않는다")
    void authFailureWhileAnotherRunDoesNotDelete() {
        String revision = saveAndReflect();
        execution(first, ExecutionStatus.RUNNING);
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString())).thenReturn(SAME);

        failures.authFailed(first.id(), PROVIDER, revision);

        verify(profiles, never()).deleteCredential(anyString(), anyString());
        assertThat(store.read(owner).find(PROVIDER).orElseThrow().state()).isEqualTo(CredentialState.REJECTED);
    }


    @Test
    @DisplayName("쓸 수 없음은 다시 쓰기로 고쳐지면 알리지 않고 고쳤다고 답하며, 고쳐지지 않으면 관리자에게 읽지 않은 것 하나만 남기고 알렸다고 답한다")
    void unavailableNotifiesAdminsOnlyWhenRewriteDoesNotFix() {
        saveAndReflect();

        assertThat(failures.unavailable(first.id(), PROVIDER)).isEqualTo(UnavailableOutcome.REPAIRED);
        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isZero();

        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString())).thenReturn(SAME);
        assertThat(failures.unavailable(first.id(), PROVIDER)).isEqualTo(UnavailableOutcome.NOTIFIED);
        // 이미 읽지 않은 알림이 있어 더하지 않아도 관리자는 알고 있다
        assertThat(failures.unavailable(second.id(), PROVIDER)).isEqualTo(UnavailableOutcome.NOTIFIED);

        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isEqualTo(1);
        assertThat(notifications(owner, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isZero();
    }


    @Test
    @DisplayName("provider 플러그인 원본이 없어 다시 쓰지 못하면 관리자에게 알리고, 자격이 없는 에이전트는 아무것도 보내지 않는다")
    void unavailableWithoutPluginSourceNotifiesAndIneligibleDoesNothing() {
        saveAndReflect();
        Agent shared = agent(owner, AgentVisibility.GROUP);
        reset(profiles);

        assertThat(failures.unavailable(shared.id(), PROVIDER)).isEqualTo(UnavailableOutcome.NONE);
        verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isZero();

        declare(false);
        assertThat(failures.unavailable(first.id(), PROVIDER)).isEqualTo(UnavailableOutcome.NOTIFIED);
        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isEqualTo(1);
    }


    @Test
    @DisplayName("서로 다른 에이전트의 쓸 수 없음이 동시에 와도 관리자 알림은 하나다")
    void concurrentUnavailableAcrossAgentsNotifiesOnce() throws Exception {
        saveAndReflect();
        CyclicBarrier bothRewrote = new CyclicBarrier(2);
        doAnswer(invocation -> {
            // 두 에이전트가 모두 다시 쓰기를 마친 뒤 함께 알림으로 넘어가게 한다
            bothRewrote.await(10, TimeUnit.SECONDS);
            return SAME;
        }).when(profiles).putCredential(anyString(), anyString(), anyString(), anyString());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = pool.submit(() -> failures.unavailable(first.id(), PROVIDER));
            Future<?> b = pool.submit(() -> failures.unavailable(second.id(), PROVIDER));
            a.get(30, TimeUnit.SECONDS);
            b.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isEqualTo(1);
    }


    private String saveAndReflect() {
        String revision = saveToken();
        reflector.reflectOwner(owner);
        return revision;
    }


    private String saveToken() {
        SealedText sealed = cipher.seal(KeyOwner.user(owner), "app_user.provider_credentials:" + owner + ":" + PROVIDER, TOKEN)
            .orElseThrow();
        String revision = UUID.randomUUID().toString();
        store.put(owner, ProviderCredential.saved(PROVIDER, sealed.keyId(), sealed.content(), "sk-a", NOW, revision));
        return revision;
    }


    private long notifications(Long userId, NotificationKind kind) {
        Long count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = ?", Long.class, userId, kind.name());
        return count == null ? 0 : count;
    }


    @Test
    @DisplayName("거절된 모델은 토큰을 다시 쓰지 않고 관리자에게만 모델 이름과 단계를 알리며, 읽은 뒤 또 거절돼도 같은 날 같은 모델은 더 알리지 않는다")
    void rejectedModelNotifiesAdminsOncePerDay() {
        saveAndReflect();
        reset(profiles);

        failures.modelRejected(first.id(), PROVIDER, "claude-sonnet-9-9", ModelTier.MEDIUM);
        jdbc.update("UPDATE notification SET read_at = created_at WHERE user_id = ?", admin);
        failures.modelRejected(second.id(), PROVIDER, "claude-sonnet-9-9", ModelTier.MEDIUM);

        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isEqualTo(1);
        assertThat(notificationRows.findAll()).filteredOn(row -> row.userId().equals(admin)).singleElement()
            .satisfies(row -> assertThat(row.body()).contains("claude-sonnet-9-9", "Medium"));
        failures.modelRejected(first.id(), PROVIDER, "claude-opus-9-9", ModelTier.HIGH);
        assertThat(notifications(admin, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isEqualTo(2);
        assertThat(notifications(owner, NotificationKind.SUBSCRIPTION_UNAVAILABLE)).isZero();
        verifyNoInteractions(profiles);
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


    private CurrentUser currentUser(Long id) {
        AppUser user = users.findById(id).orElseThrow();
        return new CurrentUser(id, user.email(), "구독", 1L, UserRole.MEMBER);
    }


    private Long user(UserRole role) {
        Long id = users.save(AppUser.of("failure-" + UUID.randomUUID() + "@example.com", "실패", 1L, role)).id();
        userIds.add(id);
        return id;
    }


    private Agent agent(Long ownerId, AgentVisibility visibility) {
        String code = "subf-" + UUID.randomUUID().toString().substring(0, 8);
        Agent saved = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, visibility, ownerId));
        agentIds.add(0, saved.id());
        return saved;
    }


    private AgentExecution execution(Agent agent, ExecutionStatus status) {
        AgentExecution saved = executions.save(AgentExecution.builder()
            .userId(agent.ownerUserId())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .model("example-model")
            .status(status)
            .startedAt(NOW)
            .build());
        executionIds.add(0, saved.id());
        return saved;
    }
}
