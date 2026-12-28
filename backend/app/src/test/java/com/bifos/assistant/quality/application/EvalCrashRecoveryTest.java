package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.startup.application.EvalStartup;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.temporal.ChronoUnit;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 두 DB 에 나눠 쓰는 사이마다 서버가 멈췄다 다시 떠 평가 DB 에 접속하는 것을 재현한다. 자리가 생기기 전의 평가 대화를 한 번 지우는 범위도 본다.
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
    EvaluationSessions sessions;

    @Autowired
    EvalCleaner cleaner;

    @Autowired
    FollowUpRepository followUps;

    @Autowired
    JdbcTemplate jdbc;

    private Long group;
    private CurrentUser evaluation;
    private Agent agent;


    @BeforeEach
    void setUp() {
        group = 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
        evaluation = user(UserRole.MEMBER);
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), Instant.now()));
        agent = agentOf(evaluation);
    }


    @Test
    @DisplayName("문항 줄만 적고 대화를 열기 전에 멈췄으면, 다시 떠서 그 문항을 끊김으로 닫고 실행 슬롯을 놓는다")
    void stoppedBeforeOpeningConversation() {
        QualityRun run = runningEval();

        startup.connect();

        assertInterruptedAndCleaned(run);
    }


    @Test
    @DisplayName("대화를 열고 그 번호를 평가 DB 에 적기 전에 멈췄으면, 다시 떠서 대화의 자리로 찾아 고정한 모델을 풀고 지울 때를 적으며, 실제 사용자의 대화와 기본 대화방은 남긴다")
    void stoppedBeforeRecordingConversation() {
        QualityRun run = runningEval();
        ModelChoice pinned = ModelChoice.of("example-provider", "pinned-model", null);
        Conversation lost = evalRuns.openConversation(run.id(), false, pinned, () -> conversation(evaluation, agent));
        Conversation synthetic = evalRuns.openConversation(run.id(), true, null, () -> conversation(evaluation, agent));
        assertThat(sessions.find(lost.id()).orElseThrow().pinned()).contains(pinned);
        List<Conversation> untouched = untouched();

        startup.connect();
        startup.connect();

        assertInterruptedAndCleaned(run);
        assertThat(List.of(lost, synthetic)).allSatisfy(conversation -> {
            assertThat(deleted(conversation.id())).isFalse();
            assertThat(sessions.find(conversation.id()).orElseThrow().uncleaned()).isEmpty();
            assertThat(sessions.find(conversation.id()).orElseThrow().deleteAfter()).isAfter(Instant.now());
        });
        assertThat(untouched).noneMatch(conversation -> deleted(conversation.id()));
    }


    @Test
    @DisplayName("문항이 할 일을 만든 직후에 멈췄으면 다시 떠서 그것을 비우고, 실제 사용자가 만든 할 일은 남긴다")
    void stoppedAfterMaking() {
        QualityRun run = runningEval();
        Conversation opened = evalRuns.openConversation(run.id(), false, null, () -> conversation(evaluation, agent));
        CurrentUser person = user(UserRole.MEMBER);
        Conversation real = conversation(person, agentOf(person));
        Long made = followUpIn(evaluation, opened);
        Long kept = followUpIn(person, real);

        startup.connect();

        assertInterruptedAndCleaned(run);
        assertThat(followUps.findById(made)).isEmpty();
        assertThat(followUps.findById(kept)).isPresent();
        assertThat(sessions.find(opened.id()).orElseThrow().deleteAfter()).isNotNull();
        followUps.deleteById(kept);
    }


    @Test
    @DisplayName("두 대화 가운데 하나만 비운 채 멈췄으면 다시 떠서 나머지만 비우고, 앞서 적은 지울 때는 바꾸지 않는다")
    void stoppedWhileCleaning() {
        QualityRun run = runningEval();
        Conversation done = evalRuns.openConversation(run.id(), false, null, () -> conversation(evaluation, agent));
        Conversation left = evalRuns.openConversation(run.id(), false, null, () -> conversation(evaluation, agent));
        Instant kept = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        assertThat(cleaner.cleanQuestion(evaluation, done.id(), null, null)).isTrue();
        sessions.cleaned(done.id(), run.publicId(), kept);
        Long made = followUpIn(evaluation, left);

        startup.connect();

        assertInterruptedAndCleaned(run);
        assertThat(followUps.findById(made)).isEmpty();
        assertThat(sessions.find(done.id())).contains(new EvaluationSession(kept, List.of()));
        assertThat(sessions.find(left.id()).orElseThrow().uncleaned()).isEmpty();
        assertThat(deleted(left.id())).isFalse();
    }


    @Test
    @DisplayName("남기지 않기로 한 앞 대화를 비우고 지우기 전에 멈췄으면 다시 떠서 그 대화를 지운다")
    void stoppedBeforeDroppingSetupConversation() {
        QualityRun run = runningEval();
        Conversation setup = evalRuns.openConversation(run.id(), false, null, () -> conversation(evaluation, agent));
        evalRuns.discardAfterCleanup(setup.id());

        startup.connect();

        assertInterruptedAndCleaned(run);
        assertThat(deleted(setup.id())).isTrue();
    }


    @Test
    @DisplayName("끊긴 시나리오가 쓰던 기본 대화방은 만든 것만 비우고 지울 때를 적지 않으며 지우지 않는다")
    void interruptedScenarioKeepsRoom() {
        Conversation room = rooms.findOrCreate(evaluation);
        QualityRun run = QualityRun.startScenario(group, QualityRunTrigger.ADMIN, ScenarioResult.started(new ScenarioDefinition("card", "카드", 1, false, "chat", null,
            List.of(new ScenarioDefinition.Step("ask", "물어", null, null)))), Instant.now().plusSeconds(3600), Instant.now());
        run.occupySlot();
        runs.save(run);
        evalRuns.holdRoom(run.id(), room.id());
        Long made = followUpIn(evaluation, room);

        startup.connect();
        startup.connect();

        assertThat(followUps.findById(made)).isEmpty();
        assertThat(deleted(room.id())).isFalse();
        assertThat(sessions.find(room.id())).contains(EvaluationSession.empty());
        QualityRun ended = runs.findById(run.id()).orElseThrow();
        assertThat(ended.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(ended.scenarioResult().cleaned()).isTrue();
        assertThat(ended.holdsSlot()).isFalse();
    }


    @Test
    @DisplayName("평가의 대화는 session 을 정하지 못하면 대화도 남기지 않는다")
    void opensConversationAndSessionTogether() {
        QualityRun run = runningEval();
        long before = conversations.count();

        assertThatThrownBy(() -> evalRuns.openConversation(run.id(), false, null, () -> {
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
    @DisplayName("배포 뒤 확인의 지울 때와 실패 알림을 적고 줄을 닫기 전에 멈췄으면, 다시 떠서 줄만 닫고 지울 때를 바꾸거나 같은 알림을 또 적지 않는다")
    void stoppedAfterNotifying() {
        CurrentUser admin = user(UserRole.ADMIN);
        QualityRun check = runs.save(QualityRun.start(group, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, Instant.now()));
        transactions.executeWithoutResult(status -> notifications.notifyOnce(admin.id(), NotificationKind.QUALITY_CHECK_FAILED, "실패", NoticeBody.sentence("본문", "본문"), null,
            check.publicId()));
        Conversation opened = sessions.open(() -> conversation(evaluation, agent), check.publicId(), null);
        // 지울 때는 줄을 닫기 전에 적는다. 그 사이에 멈췄다
        Instant kept = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        sessions.deleteAfter(opened.id(), kept);

        startup.connect();
        startup.connect();

        assertThat(sessions.find(opened.id())).contains(new EvaluationSession(kept, List.of()));
        assertThat(runs.findById(check.id()).orElseThrow().status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(notificationRows.findAll().stream().filter(row -> row.userId().equals(admin.id()))).hasSize(1);
    }


    @Test
    @DisplayName("배포 뒤 확인이 대화를 열고 결과를 적기 전에 멈췄으면 다시 떠서 지울 때를 적고, 실제 사용자의 대화와 기본 대화방은 남긴다")
    void stoppedBeforeRecordingFeature() {
        QualityRun check = runs.save(QualityRun.start(group, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, Instant.now()));
        Conversation lost = sessions.open(() -> conversation(evaluation, agent), check.publicId(), null);
        List<Conversation> untouched = untouched();

        startup.connect();

        assertThat(runs.findById(check.id()).orElseThrow().status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(sessions.find(lost.id()).orElseThrow().uncleaned()).isEmpty();
        assertThat(sessions.find(lost.id()).orElseThrow().deleteAfter()).isAfter(Instant.now());
        assertThat(untouched).noneMatch(conversation -> deleted(conversation.id()));
    }


    @Test
    @DisplayName("끊긴 배포 뒤 확인이 기본 대화방에 남긴 것을 비우지 못해도, 다시 뜨면 모델 고정은 풀리고 비울 것은 남는다")
    void interruptedCheckUnpinsRoomEvenWhenCleaningFails() {
        Conversation room = rooms.findOrCreate(evaluation);
        QualityRun check = runs.save(QualityRun.start(group, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, Instant.now()));
        sessions.hold(room.id(), check.publicId(), Instant.now(), ModelChoice.of("example-provider", "pinned-model", "low"));
        MadeThing unreadable = new MadeThing(DeployCheckCleaner.FIRED_TASK, "not-a-task-number");
        sessions.made(room.id(), check.publicId(), unreadable);

        startup.connect();

        EvaluationSession left = sessions.find(room.id()).orElseThrow();
        assertThat(left.pinned()).isEmpty();
        assertThat(left.of(check.publicId()).orElseThrow().made()).containsExactly(unreadable);
        assertThat(deleted(room.id())).isFalse();
    }


    @Test
    @DisplayName("기동 처리를 두 번 돌려도 닫은 평가와 남긴 대화의 자리가 그대로다")
    void connectsTwice() {
        QualityRun run = runningEval();
        Conversation opened = evalRuns.openConversation(run.id(), false, null, () -> conversation(evaluation, agent));
        startup.connect();
        QualityRun once = runs.findById(run.id()).orElseThrow();
        EvaluationSession session = sessions.find(opened.id()).orElseThrow();

        startup.connect();

        assertThat(runs.findById(run.id()).orElseThrow()).usingRecursiveComparison().isEqualTo(once);
        assertThat(sessions.find(opened.id())).contains(session);
        assertThat(deleted(opened.id())).isFalse();
    }


    @Test
    @DisplayName("결과가 쌓인 평가 DB 에서도 자리가 없는 지난 평가 대화를 지우고 결과의 링크를 빼며, 실제 사용자의 대화와 기본 대화방, 새로 연 평가 대화는 남긴다")
    void dropsOnlyConversationsWithoutSession() {
        Conversation left = conversation(evaluation, agent);
        Conversation recent = conversation(evaluation, agent);
        QualityRun past = QualityRun.startEval(group, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), LONG_AGO);
        past.recordEval(past.evalResult().withItem(
            new ItemResult("b", "q", EvalItemStatus.FAILED, "TIMED_OUT", List.of(), 0, LONG_AGO, left.id(), left.publicId(), List.of(), false)).markCleaned());
        past.finish(QualityRunStatus.FAILED, LONG_AGO.plusSeconds(60));
        runs.save(past);
        QualityRun check = runs.save(QualityRun.start(group, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, Instant.now()));
        Conversation opened = sessions.open(() -> conversation(evaluation, agent), check.publicId(), null);
        List<Conversation> untouched = untouched();

        startup.connect();
        startup.connect();

        assertThat(deleted(left.id())).isTrue();
        assertThat(deleted(recent.id())).as("연 때는 보지 않는다").isTrue();
        assertThat(deleted(opened.id())).as("자리가 있는 새 평가 대화").isFalse();
        assertThat(untouched).noneMatch(conversation -> deleted(conversation.id()));
        assertThat(runs.findById(past.id()).orElseThrow().evalResult().items()).singleElement()
            .satisfies(item -> assertThat(item.conversationPublicId()).isNull());
    }


    /** 어느 정리도 지우면 안 되는 오래된 대화다. 실제 사용자의 대화와 기본 대화방, 평가 사용자의 기본 대화방이다. */
    private List<Conversation> untouched() {
        CurrentUser person = user(UserRole.MEMBER);
        return List.of(createdAt(conversation(person, agentOf(person)), LONG_AGO), createdAt(rooms.findOrCreate(person), LONG_AGO),
            createdAt(rooms.findOrCreate(evaluation), LONG_AGO));
    }


    private Long followUpIn(CurrentUser owner, Conversation conversation) {
        return followUps.save(FollowUp.opened(owner.id(), conversation.id(), "보험 서류", "crash-" + UUID.randomUUID(), null, false, Instant.now())).id();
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
            CredentialScope.SHARED_HOUSEHOLD, owner.id())));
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
