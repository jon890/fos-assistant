package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.FeatureResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.startup.application.EvalStartup;
import com.bifos.assistant.quality.store.infra.repository.EvalRunRows;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 두 DB 에 나눠 쓰는 사이마다 서버가 멈췄다 다시 떠 평가 DB 에 접속하는 것을 재현한다. 결과 줄을 잃은 지난 대화를 한 번 지우는 범위도 본다.
 */
@BackendIntegrationTest
class EvalCrashRecoveryTest {

    private static final Instant LONG_AGO = Instant.parse("2020-01-01T00:00:00Z");

    @Autowired
    EvalStartup startup;

    @Autowired
    EvalRuns evalRuns;

    @Autowired
    EvalRunStore runs;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    RoomConversations rooms;

    @Autowired
    NotificationService notifications;

    @Autowired
    NotificationRepository notificationRows;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private Long group;
    private CurrentUser evaluation;
    private Agent agent;


    @BeforeEach
    void setUp() {
        EvalRunRows.clear(runs);
        group = 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
        evaluation = user(UserRole.MEMBER);
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), Instant.now()));
        agent = agentOf(evaluation);
    }


    @AfterEach
    void tearDown() {
        EvalRunRows.clear(runs);
        jdbc.update("DELETE FROM quality_model_call");
    }


    @Test
    @DisplayName("문항 줄만 적고 대화를 열기 전에 멈췄으면, 다시 떠서 그 문항을 끊김으로 닫고 실행 슬롯을 놓는다")
    void stoppedBeforeOpeningConversation() {
        QualityRun run = runningEval();

        startup.connect();

        assertInterruptedAndCleaned(run);
    }


    @Test
    @DisplayName("대화를 열고 그 번호를 평가 DB 에 적기 전에 멈췄으면, 다시 떠서 평가 번호가 든 session 으로 그 대화를 찾아 지우고 다른 대화는 남긴다")
    void stoppedBeforeRecordingConversation() {
        QualityRun run = runningEval();
        Conversation lost = evalRuns.openConversation(run.id(), false, () -> conversation(evaluation, agent));
        Conversation synthetic = evalRuns.openConversation(run.id(), true, () -> conversation(evaluation, agent));
        Conversation other = conversation(evaluation, agent);

        startup.connect();

        assertInterruptedAndCleaned(run);
        assertThat(deleted(lost.id())).isTrue();
        assertThat(deleted(synthetic.id())).isTrue();
        assertThat(deleted(other.id())).as("이 평가의 session 이 아니다").isFalse();
    }


    @Test
    @DisplayName("평가의 대화는 session 을 정하지 못하면 대화도 남기지 않는다")
    void opensConversationAndSessionTogether() {
        QualityRun run = runningEval();
        long before = conversations.count();

        assertThatThrownBy(() -> evalRuns.openConversation(run.id(), false, () -> {
            Conversation taken = conversation(evaluation, agent);
            taken.assignNewSession("taken");
            return conversations.saveAndFlush(taken);
        })).isInstanceOf(IllegalStateException.class);

        assertThat(conversations.count()).isEqualTo(before);
    }


    @Test
    @DisplayName("평가 줄을 닫고 비서 DB 의 호출 순번을 비우기 전에 멈췄으면, 다시 떠서 남은 순번을 비운다")
    void stoppedBeforeClearingModelCalls() {
        jdbc.update("INSERT INTO quality_model_call (run_public_id, execution_id, session_id, turn_key, sequence_no, expected_count) VALUES (?, 1, 's', ?, 1, NULL)",
            UUID.randomUUID(), "a".repeat(64));

        startup.connect();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quality_model_call", Long.class)).isZero();
    }


    @Test
    @DisplayName("배포 뒤 확인의 실패 알림을 적고 줄을 닫기 전에 멈췄으면, 다시 떠서 줄만 닫고 같은 알림을 또 적지 않는다")
    void stoppedAfterNotifying() {
        CurrentUser admin = user(UserRole.ADMIN);
        QualityRun check = runs.save(QualityRun.start(group, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, Instant.now()));
        transactions.executeWithoutResult(status -> notifications.notifyOnce(admin.id(), NotificationKind.QUALITY_CHECK_FAILED, "실패", NoticeBody.sentence("본문", "본문"), null,
            check.publicId()));

        startup.connect();

        assertThat(runs.findById(check.id()).orElseThrow().status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(notificationRows.findAll().stream().filter(row -> row.userId().equals(admin.id()))).hasSize(1);
    }


    @Test
    @DisplayName("배포 뒤 확인이 대화를 열고 결과를 적기 전에 멈췄으면 그 대화만 지우고, 결과에 적은 대화와 평가의 대화, 확인 전의 대화는 남긴다")
    void stoppedBeforeRecordingFeature() {
        runs.save(QualityRun.startEval(2L, QualityRunTrigger.ADMIN, 0, EvalResult.started(null, List.of()), LONG_AGO));
        Conversation before = createdAt(conversation(evaluation, agent), Instant.now().minusSeconds(120));
        QualityRun check = QualityRun.start(group, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, Instant.now().minusSeconds(60));
        Conversation recorded = createdAt(conversation(evaluation, agent), Instant.now().minusSeconds(30));
        check.record(new FeatureResult(QualityFeature.SEARCH, FeatureStatus.PASSED, null, 1, recorded.publicId(), List.of()), 1);
        runs.save(check);
        Conversation lost = createdAt(conversation(evaluation, agent), Instant.now().minusSeconds(20));
        Conversation ofEval = createdAt(conversation(evaluation, agent), Instant.now().minusSeconds(20));
        jdbc.update("UPDATE conversation SET hermes_root_session_id = ? WHERE id = ?", RunSession.newQualitySessionId(UUID.randomUUID()), ofEval.id());

        startup.connect();

        assertThat(deleted(lost.id())).isTrue();
        assertThat(List.of(before, recorded, ofEval)).noneMatch(conversation -> deleted(conversation.id()));
    }


    @Test
    @DisplayName("기동 처리를 두 번 돌려도 닫은 평가와 남긴 대화가 그대로다")
    void connectsTwice() {
        QualityRun run = runningEval();
        Conversation later = createdAt(conversation(evaluation, agent), Instant.now().plusSeconds(3600));
        startup.connect();
        QualityRun once = runs.findById(run.id()).orElseThrow();

        startup.connect();

        assertThat(runs.findById(run.id()).orElseThrow()).usingRecursiveComparison().isEqualTo(once);
        assertThat(deleted(later.id())).isFalse();
    }


    @Test
    @DisplayName("결과 줄을 잃은 지난 평가 대화를 지울 때 실제 사용자의 대화와 평가 사용자의 기본 대화방은 남긴다")
    void dropsOnlyEvaluationConversations() {
        CurrentUser person = user(UserRole.MEMBER);
        Conversation real = createdAt(conversation(person, agentOf(person)), LONG_AGO);
        Conversation room = createdAt(rooms.findOrCreate(evaluation), LONG_AGO);
        Conversation personRoom = createdAt(rooms.findOrCreate(person), LONG_AGO);
        Conversation left = createdAt(conversation(evaluation, agent), LONG_AGO);

        startup.connect();

        assertThat(deleted(left.id())).isTrue();
        assertThat(List.of(real, room, personRoom)).noneMatch(conversation -> deleted(conversation.id()));
    }


    @Test
    @DisplayName("지난 대화를 지우는 동안 시작한 평가의 대화는, 첫 실행을 읽은 때가 그 앞이든 뒤든 지우지 않는다")
    void keepsConversationsOfEvalStartedMeanwhile() {
        // 이번 서버가 뜬 뒤에 만든 대화다. 실행을 아직 못 읽었으면 서버가 뜬 때가 기준이다
        Conversation startedNow = createdAt(conversation(evaluation, agent), Instant.now().plusSeconds(60));
        Conversation left = createdAt(conversation(evaluation, agent), LONG_AGO);
        startup.connect();
        assertThat(deleted(left.id())).isTrue();
        assertThat(deleted(startedNow.id())).isFalse();

        // 앞 서버가 새 구조로 돌린 평가다. 실행 줄이 대화보다 먼저 시작하므로 첫 실행이 기준이다
        Instant firstRun = LONG_AGO.plusSeconds(1000);
        runs.save(QualityRun.startEval(group, QualityRunTrigger.ADMIN, 0, EvalResult.started(null, List.of()), firstRun));
        Conversation ofRun = createdAt(conversation(evaluation, agent), firstRun.plusSeconds(1));
        Conversation beforeRun = createdAt(conversation(evaluation, agent), firstRun.minusSeconds(1));
        startup.connect();
        assertThat(deleted(beforeRun.id())).isTrue();
        assertThat(deleted(ofRun.id())).isFalse();
    }


    /** 슬롯을 쥐고 문항 하나를 막 시작한 평가다. 대화 번호는 아직 없다. */
    private QualityRun runningEval() {
        QualityRun run = QualityRun.startEval(group, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), Instant.now());
        run.recordEval(run.evalResult().withItem(new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, Instant.now(), null, null, List.of(), false)));
        run.occupySlot();
        return runs.save(run);
    }


    private void assertInterruptedAndCleaned(QualityRun run) {
        QualityRun ended = runs.findById(run.id()).orElseThrow();
        assertThat(ended.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(ended.evalResult().items()).singleElement().extracting(ItemResult::reasonCode).isEqualTo(EvalRuns.INTERRUPTED);
        assertThat(ended.cleaned()).isTrue();
        assertThat(ended.holdsSlot()).isFalse();
    }


    private CurrentUser user(UserRole role) {
        String email = "crash-" + UUID.randomUUID() + "@example.com";
        return EvaluationUserService.asCurrentUser(users.save(AppUser.of(email, "검사 사용자", group, role)));
    }


    private Agent agentOf(CurrentUser owner) {
        String code = "crash-" + UUID.randomUUID().toString().substring(0, 8);
        return primaries.ensure(owner, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id())));
    }


    private Conversation conversation(CurrentUser owner, Agent assistant) {
        return conversations.save(Conversation.startedBy(owner.id(), "평가", assistant.id(), Instant.now()));
    }


    private Conversation createdAt(Conversation conversation, Instant at) {
        jdbc.update("UPDATE conversation SET created_at = ? WHERE id = ?", Timestamp.from(at), conversation.id());
        return conversation;
    }


    private boolean deleted(Long conversationId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE id = ? AND deleted_at IS NOT NULL", Long.class, conversationId) == 1;
    }
}
