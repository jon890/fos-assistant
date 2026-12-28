package com.bifos.assistant.orchestration;

import static com.bifos.assistant.testsupport.PersonalAccountChoice.CATEGORY;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.PERSONAL_PROVIDER;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.SHARED_PROVIDER;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.providerOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.PersonalAccountChoice;
import com.bifos.assistant.testsupport.SmallExecutionLimit;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 맡긴 스킬과 사람이 시작한 계획이 받을 때 정한 AI 계정으로 끝나는지 본다(docs/features/admin/usage-daily-quota/design.md 의 "이어 하기" 표).
 *
 * <p>받은 뒤 대화의 선택과 계획을 만든 실행의 줄을 모두 반대 계정으로 바꾼다. 둘 가운데 하나를 따르면 다른 계정으로 돈다. 사용자 자리는 둘이라 먼저 붙잡은 일이 뒤의 일을 줄 세운다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
@SmallExecutionLimit
class AcceptedAccountTest extends SubtaskTestSupport {

    private static final String SKILL = "position-recommender";

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    SkillDelegations skills;

    @Autowired
    SkillService skillService;

    @Autowired
    WorkPlanDrafts drafts;

    @Autowired
    WorkPlanStarts starts;

    @Autowired
    WorkDelegations works;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ApplicationContext context;

    @Autowired
    TransactionTemplate transactions;

    private PersonalAccountChoice account;
    private Long conversationId;
    private AgentExecution origin;


    @BeforeEach
    void setUp() {
        account = new PersonalAccountChoice(context, dad, worker);
        doReturn(new SkillList(List.of(new SkillListItem(SKILL, "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && WORKER.equals(agent.code())));
        conversationId = originTurn().conversationId();
    }


    @AfterEach
    void tearDown() {
        // 결과 답까지 끝난 뒤에 계정 설정을 지운다. 먼저 지우면 남은 답이 구독을 찾지 못해 끝나지 않는다
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
        releaseGates();
        account.clear();
    }


    @ParameterizedTest(name = "받을 때 자기 구독 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("줄을 서는 동안 대화의 계정을 바꿔도 맡긴 스킬의 시작, 로그인 뒤 이어 하기, 다시 시도, 결과 답이 모두 받을 때의 계정이다")
    void skillFinishesOnAcceptedAccount(boolean personal) {
        originOn(personal);
        fillUserSlots();
        String mark = held("[스킬]");
        Long work = askSkill(mark);
        assertThat(row(work, 0).status()).isEqualTo(SubtaskStatus.WAITING);
        assertAccepted(work, personal);
        switchAccount(!personal);

        releaseUserSlots();
        eventually(() -> submitted(mark), "자리가 나 스킬이 시작한다");
        DelegatedSubtask running = row(work, 0);
        UUID handoff = insertAction(running.currentExecutionId(), conversationId, null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다린다");
        String session = running.runtimeSessionId();
        AtomicInteger calls = new AtomicInteger();
        stub().willAnswer(command -> result(command.sessionId(),
            session.equals(command.sessionId()) && calls.getAndIncrement() == 0 ? "failed" : "completed", "답"));
        loggedIn(handoff);
        buttons.close(dad, conversationId, handoff, HandoffCloseOutcome.DONE);

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "한 번 실패한 뒤 다시 해 끝난다");
        assertThat(stub().received().stream().filter(command -> session.equals(command.sessionId())).map(HermesRunCommand::provider))
            .containsExactly(providerOf(personal), providerOf(personal), providerOf(personal));
        // 결과 답에는 지시가 아니라 스킬 이름이 실린다
        assertAnsweredOn(SKILL, personal);
    }


    @ParameterizedTest(name = "받을 때 자기 구독 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("사람이 시작한 계획은 뒤 단계를 기다리는 동안 계정을 바꿔도 모든 단계와 결과 답이 시작할 때의 계정이고, 줄마다 같은 값을 적는다")
    void planFinishesOnAcceptedAccount(boolean personal) {
        originOn(personal);
        String first = held("[앞 단계]");
        String second = held("[뒤 단계]");
        Long work = plan(planStep("a", first, WORKER), planStep("b", second, WORKER, "a"));
        assertThat(row(work, 0).quotaScope()).as("시작하기 전에는 정하지 않는다").isNull();

        start(work);
        assertAccepted(work, personal);
        eventually(() -> submitted(first), "앞 단계가 시작한다");
        switchAccount(!personal);
        release(first);
        eventually(() -> submitted(second), "뒤 단계가 시작한다");
        release(second);

        eventually(() -> statuses(work).stream().allMatch(SubtaskStatus.SUCCEEDED::equals), "두 단계가 끝난다");
        assertThat(providersOf(first)).containsExactly(providerOf(personal));
        assertThat(providersOf(second)).containsExactly(providerOf(personal));
        assertAnsweredOn(first, personal);
    }


    @Test
    @DisplayName("공용으로 맡긴 일이 사람 손을 기다리는 동안 하루 한도를 다 써도, 카드를 마치거나 결제가 이어 가기를 부르면 시작한 공용 계정으로 끝난다")
    void waitingWorkResumesOnSharedAfterQuotaRunsOut() {
        originOn(false);
        String mark = held("[기다리는 일]");
        Long work = create(origin, step(mark));
        eventually(() -> submitted(mark), "일이 시작한다");
        String session = row(work, 0).runtimeSessionId();
        UUID handoff = insertAction(row(work, 0).currentExecutionId(), conversationId, null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다린다");
        quotas.changeLimit(dad.id(), 0L);

        loggedIn(handoff);
        buttons.close(dad, conversationId, handoff, HandoffCloseOutcome.DONE);
        scheduler.requestResume(dad.id(), row(work, 0).id());

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "이어서 끝난다");
        assertThat(stub().received().stream().filter(command -> session.equals(command.sessionId())).map(HermesRunCommand::provider))
            .as("처음과 이어 간 실행").containsExactly(SHARED_PROVIDER, SHARED_PROVIDER);
        assertAnsweredOn(mark, false);
    }


    @Test
    @DisplayName("하루 한도를 다 쓴 뒤 맡긴 스킬은 넘길 구독이 있으면 그 계정을 적어 돌고, 없으면 질문과 하위 작업을 남기지 않고 거절한다")
    void skillSwitchesOrIsRefusedWhenQuotaIsExhausted() {
        originOn(false);
        quotas.changeLimit(dad.id(), 0L);

        Long work = askSkill("[넘긴 스킬]");
        assertAccepted(work, true);
        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "구독으로 끝난다");
        assertThat(providersOf("[넘긴 스킬]")).containsExactly(PERSONAL_PROVIDER);
        assertAnsweredOn(SKILL, true);

        account.removeSubscription();
        long rows = subtasks.count();
        assertExhausted(() -> skills.delegate(dad, conversationId, WORKER, "/" + WORKER + " · " + SKILL + " [거절된 스킬]", TextSource.PERSON));
        // 앞 스킬의 결과 답이 이때 저장될 수 있어 메시지 수로 보지 않는다
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).noneMatch(message -> message.content().contains("[거절된 스킬]"));
        assertThat(subtasks.count()).isEqualTo(rows);
    }


    @Test
    @DisplayName("맡긴 스킬은 줄을 서는 동안 한도를 다 써도 받을 때 정한 공용 계정으로 끝나고 결과도 같은 계정으로 온다")
    void queuedSkillFinishesOnSharedAfterQuotaRunsOut() {
        originOn(false);
        fillUserSlots();
        Long work = askSkill("[줄 선 스킬]");
        quotas.changeLimit(dad.id(), 0L);

        releaseUserSlots();

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "자리가 나 끝난다");
        assertThat(providersOf("[줄 선 스킬]")).containsExactly(SHARED_PROVIDER);
        assertAnsweredOn(SKILL, false);
    }


    @Test
    @DisplayName("하루 한도를 다 쓴 뒤 시작한 계획은 넘길 구독이 있으면 모든 단계가 그 구독으로 돌고, 없으면 시작 전 그대로 남아 한도가 채워진 뒤 공용으로 시작한다")
    void planSwitchesOrStaysPlannedWhenQuotaIsExhausted() {
        originOn(false);
        quotas.changeLimit(dad.id(), 0L);
        Long switched = plan(planStep("a", "[넘긴 앞]", WORKER), planStep("b", "[넘긴 뒤]", CHIEF, "a"));
        start(switched);
        assertAccepted(switched, true);
        eventually(() -> statuses(switched).stream().allMatch(SubtaskStatus.SUCCEEDED::equals), "두 단계가 끝난다");
        assertThat(providersOf("[넘긴 앞]")).containsExactly(PERSONAL_PROVIDER);
        assertThat(providersOf("[넘긴 뒤]")).containsExactly(PERSONAL_PROVIDER);

        account.removeSubscription();
        Long kept = plan(planStep("a", "[남은 계획]", WORKER));
        assertExhausted(() -> start(kept));
        assertThat(row(kept, 0).status()).isEqualTo(SubtaskStatus.PLANNED);
        assertThat(row(kept, 0).quotaScope()).isNull();

        quotas.changeLimit(dad.id(), null);
        start(kept);
        assertAccepted(kept, false);
        eventually(() -> row(kept, 0).status() == SubtaskStatus.SUCCEEDED, "공용으로 끝난다");
        assertThat(providersOf("[남은 계획]")).containsExactly(SHARED_PROVIDER);
    }


    @Test
    @DisplayName("바뀐 계획이라 시작을 거절하면 자기 구독으로 넘어간다고 알리지 않고, 실제로 시작한 때에 하나만 알린다")
    void announcesSwitchOnlyWhenPlanStarts() {
        originOn(false);
        quotas.changeLimit(dad.id(), 0L);
        Long work = plan(planStep("a", "[알릴 계획]", WORKER));

        assertThatThrownBy(() -> starts.request(dad, conversationId, work, Instant.EPOCH, Map.of())).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PLAN_CHANGED));
        assertThat(switchedNotices()).isZero();

        start(work);
        assertThat(switchedNotices()).isOne();
        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "구독으로 끝난다");
    }


    private long switchedNotices() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'SHARED_QUOTA_SWITCHED'", Long.class, dad.id());
    }


    @Test
    @DisplayName("공용으로 시작한 계획은 도는 동안 하루 한도를 다 써도 남은 단계까지 공용으로 돈다")
    void startedPlanFinishesOnSharedAfterQuotaRunsOut() {
        originOn(false);
        String first = held("[앞 단계]");
        Long work = plan(planStep("a", first, CHIEF), planStep("b", "[뒤 단계]", WORKER, "a"));
        start(work);
        eventually(() -> submitted(first), "앞 단계가 시작한다");
        quotas.changeLimit(dad.id(), 0L);
        release(first);

        eventually(() -> statuses(work).stream().allMatch(SubtaskStatus.SUCCEEDED::equals), "두 단계가 끝난다");
        assertThat(providersOf("[뒤 단계]")).containsExactly(SHARED_PROVIDER);
    }


    @Test
    @DisplayName("비서가 맡긴 일은 하루 한도를 다 써도 비서가 도는 계정으로 끝까지 돈다")
    void delegationFollowsAssistantAccountWhenQuotaIsExhausted() {
        originOn(false);
        AgentExecution shared = origin;
        originOn(true);
        quotas.changeLimit(dad.id(), 0L);

        Long own = create(origin, step("[구독이 맡긴 일]"));
        Long kept = create(shared, step("[공용이 맡긴 일]"));

        eventually(() -> row(own, 0).status() == SubtaskStatus.SUCCEEDED, "구독으로 도는 비서가 맡긴 일은 끝난다");
        assertThat(providersOf("[구독이 맡긴 일]")).containsExactly(PERSONAL_PROVIDER);
        eventually(() -> row(kept, 0).status() == SubtaskStatus.SUCCEEDED, "공용 비서가 맡긴 일은 끝난다");
        assertThat(providersOf("[공용이 맡긴 일]")).containsExactly(SHARED_PROVIDER);
    }


    @Test
    @DisplayName("구독이 없어진 비서가 하루 한도를 다 쓴 뒤 맡긴 일은 자동으로 다시 하지 않고 한도를 까닭으로 실패한다")
    void delegationFailsOnceWhenSubscriptionIsGoneAndQuotaIsExhausted() {
        originOn(true);
        account.removeSubscription();
        quotas.changeLimit(dad.id(), 0L);

        Long work = create(origin, step("[한도로 못 맡긴 일]"));

        eventually(() -> row(work, 0).status() == SubtaskStatus.FAILED, "맡기기가 실패한다");
        assertThat(row(work, 0).retryCount()).as("자동으로 다시 하지 않는다").isZero();
        assertThat(executions.findById(row(work, 0).currentExecutionId()).orElseThrow().errorCode())
            .isEqualTo(ErrorCode.SHARED_QUOTA_EXHAUSTED.name());
        assertThat(providersOf("[한도로 못 맡긴 일]")).isEmpty();
        deliverRemaining();
    }


    private static void assertExhausted(ThrowingCallable request) {
        assertThatThrownBy(request).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SHARED_QUOTA_EXHAUSTED));
    }


    @Test
    @DisplayName("줄을 서는 동안 받을 때의 구독이 없어지면 스킬과 계획, 그 결과 답 모두 공용으로 돌지 않고 실패한다")
    void stopsWhenAcceptedSubscriptionIsGone() {
        originOn(true);
        fillUserSlots();
        Long skill = askSkill("[끊긴 스킬]");
        Long plan = plan(planStep("a", "[끊긴 계획]", WORKER));
        start(plan);
        account.removeSubscription();

        releaseUserSlots();

        eventually(() -> row(skill, 0).status() == SubtaskStatus.FAILED && row(plan, 0).status() == SubtaskStatus.FAILED, "둘 다 실패한다");
        assertThat(providersOf("[끊긴 스킬]")).isEmpty();
        assertThat(providersOf("[끊긴 계획]")).isEmpty();
        deliverRemaining();
        assertThat(stub().received()).as("결과 답도 공용으로 돌지 않는다").noneMatch(command -> command.input().contains(RESULT_ANSWER));
    }


    @Test
    @DisplayName("자기 구독으로 만든 계획은 시작을 누르기 전에 구독이 없어져도 공용으로 정하지 않고, 단계와 결과 답이 모두 공용으로 돌지 않는다")
    void planStartedWithoutSubscriptionDoesNotTurnShared() {
        originOn(true);
        Long work = plan(planStep("a", "[구독 없는 시작]", WORKER));
        account.removeSubscription();

        start(work);

        assertAccepted(work, true);
        eventually(() -> row(work, 0).status() == SubtaskStatus.FAILED, "공용으로 돌지 않고 실패한다");
        deliverRemaining();
        assertThat(stub().received()).noneMatch(command -> command.input().contains("[구독 없는 시작]"));
        assertThat(executions.findById(row(work, 0).currentExecutionId()).orElseThrow().errorCode())
            .as("단계의 실행 기록에 까닭이 남는다").isEqualTo(ErrorCode.MODEL_CATEGORY_UNAVAILABLE.name());
        eventually(() -> jdbc.queryForObject("SELECT COUNT(*) FROM result_delivery WHERE conversation_id = ? AND status = 'FAILED'", Long.class,
            conversationId) == 1, "결과 답은 다시 보낼 수 있는 실패로 남는다");
    }


    @Test
    @DisplayName("모델 목록을 읽지 못하는 때에 시작해도 계획의 계정은 계획을 만든 답의 구독으로 적는다")
    void planStartKeepsSubscriptionWhenCatalogIsUnreadable() {
        originOn(true);
        Long work = plan(planStep("a", "[목록 없는 시작]", WORKER));
        account.failCatalog(worker, agents.findById(origin.agentId()).orElseThrow());

        start(work);

        assertAccepted(work, true);
        eventually(() -> row(work, 0).status().terminal(), "단계가 끝난다");
        deliverRemaining();
        assertThat(stub().received().stream().filter(command -> command.input().contains("[목록 없는 시작]")).map(HermesRunCommand::provider))
            .doesNotContain(SHARED_PROVIDER);
    }


    @Test
    @DisplayName("비서가 답 안에서 맡긴 일과 비서가 바로 시작한 계획에는 계정을 적지 않는다")
    void leavesAssistantWorkUnmarked() {
        originOn(true);
        Long delegated = create(origin, step("[답 안에서]"));
        Long plan = plan(planStep("a", "[바로 시작]", WORKER));

        assertThat(starts.automatic(dad, conversationId, plan, row(plan, 0).createKey())).isTrue();

        assertThat(List.of(row(delegated, 0), row(plan, 0))).allSatisfy(row -> {
            assertThat(row.quotaScope()).isNull();
            assertThat(row.modelCategory()).isNull();
        });
    }


    @Test
    @DisplayName("품질 평가에서 나온 계획은 사람이 시작해도 평가 표시를 그대로 둔다")
    void keepsEvaluationMark() {
        originOn(true);
        Long work = plan(planStep("a", "[평가]", WORKER));
        jdbc.update("UPDATE delegated_subtask SET quota_scope = 'EVALUATION' WHERE work_id = ?", work);

        start(work);

        assertThat(row(work, 0).quotaScope()).isEqualTo(QuotaScope.EVALUATION);
        assertThat(row(work, 0).modelCategory()).isNull();
    }


    @Test
    @DisplayName("받은 계획의 끝난 단계를 비서가 고쳐 다시 시키면 받을 때의 계정이 아니라 일을 맡긴 실행의 계정으로 돈다")
    void redoneStepLeavesAcceptedAccount() {
        originOn(true);
        String open = held("[열린 단계]");
        Long work = plan(planStep("a", "[끝난 단계]", WORKER), planStep("b", open, WORKER));
        start(work);
        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "앞 단계가 끝난다");
        switchAccount(false);

        WorkCreated redone = works.create(dad, origin, "redo-" + UUID.randomUUID(), List.of(new WorkStep("a", "다시", WORKER, "[다시 단계] 를 한다",
            List.of(), List.of(), row(work, 0).id())), work, null, Map.of());

        assertThat(redone.accepted()).as("결과: %s", redone).isTrue();
        eventually(() -> submitted("[다시 단계]"), "다시 시킨 단계가 시작한다");
        assertThat(providersOf("[다시 단계]")).containsExactly(SHARED_PROVIDER);
        release(open);
    }


    @Test
    @DisplayName("계정을 적기 전에 읽어 둔 줄을 저장해도 적은 계정을 덮지 않는다")
    void staleRowDoesNotEraseAccount() {
        originOn(true);
        Long work = plan(planStep("a", "[옛 줄]", WORKER));
        DelegatedSubtask stale = row(work, 0);
        transactions.executeWithoutResult(status -> subtasks.acceptPlan(work, QuotaScope.PERSONAL, CATEGORY));

        subtasks.saveAndFlush(stale);

        assertAccepted(work, true);
    }


    /** 대화가 그 계정을 고른 채 비서가 답한다. 그 답이 계획을 만든다. */
    private void originOn(boolean personal) {
        account.choose(conversationId, personal);
        origin = executions.findById(chat.send(dad, conversationId, "맡길 일을 정한다", CHIEF).executionId()).orElseThrow();
        assertThat(origin.provider()).isEqualTo(providerOf(personal));
    }


    /** 대화의 선택과 계획을 만든 실행의 줄을 모두 그 계정으로 바꾼다. */
    private void switchAccount(boolean personal) {
        account.choose(conversationId, personal);
        jdbc.update("UPDATE agent_execution SET provider = ?, quota_scope = ? WHERE id = ?",
            providerOf(personal), personal ? "PERSONAL" : "SHARED", origin.id());
    }


    /** 전하지 못한 결과를 모두 한 번씩 전해 본다. 깨우기는 실패한 대화를 30초 쉬므로 기다리지 않고 직접 부른다. */
    private void deliverRemaining() {
        eventually(() -> {
            try {
                TurnHandle handle = turns.open(dad.id(), conversationId);
                try {
                    chat.runDelegationResults(dad, conversationId, handle, event -> {
                    }, deferred -> {
                    });
                } finally {
                    turns.close(handle);
                }
            } catch (ApiException ex) {
                // 구독이 없어 실패한 묶음이거나 깨우기가 먼저 연 답이 도는 중이다
                assertThat(ex.code()).isIn(ErrorCode.MODEL_CATEGORY_UNAVAILABLE, ErrorCode.HERMES_UNAVAILABLE, ErrorCode.CONVERSATION_BUSY, ErrorCode.USER_BUSY);
            }
            return subtasks.findFinishedWithUndeliveredRuns(Instant.EPOCH).isEmpty();
        }, "남은 결과를 모두 전해 본다");
    }


    private void fillUserSlots() {
        create(origin, step(held("[자리 하나]")), step(held("[자리 둘]")));
        eventually(() -> submitted("[자리 하나]") && submitted("[자리 둘]"), "사용자 자리가 찬다");
    }


    private void releaseUserSlots() {
        release("[자리 하나]");
        release("[자리 둘]");
    }


    private Long askSkill(String mark) {
        skills.delegate(dad, conversationId, WORKER, "/" + WORKER + " · " + SKILL + " " + mark, TextSource.PERSON);
        return subtasks.findAll().stream().filter(row -> row.originExecutionId() == null).findFirst().orElseThrow().workId();
    }


    private Long plan(PlanStep... steps) {
        WorkCreated saved = drafts.save(dad, origin, "plan-" + UUID.randomUUID(), new PlanDraft(List.of(steps), List.of(), List.of(), null, "계획"));
        assertThat(saved.accepted()).as("결과: %s", saved).isTrue();
        return saved.workId();
    }


    private static PlanStep planStep(String key, String mark, String agent, String... after) {
        return new PlanStep(key, mark + " 이름", mark + " 를 찾는다", agent, mark + " 를 한다", List.of(after));
    }


    private void start(Long work) {
        starts.request(dad, conversationId, work, row(work, 0).plannedAt(), Map.of());
    }


    private void assertAccepted(Long work, boolean personal) {
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(work)).isNotEmpty().allSatisfy(row -> {
            assertThat(row.quotaScope()).isEqualTo(personal ? QuotaScope.PERSONAL : QuotaScope.SHARED);
            assertThat(row.modelCategory()).isEqualTo(personal ? CATEGORY : null);
        });
    }


    private List<String> providersOf(String mark) {
        return stub().received().stream()
            .filter(command -> instructionOf(command.input()).contains(mark) && !command.input().contains(RESULT_ANSWER))
            .map(HermesRunCommand::provider).toList();
    }


    /** 그 일의 결과를 전한 답이 그 계정으로 돌았다. */
    private void assertAnsweredOn(String mark, boolean personal) {
        eventually(() -> !answers(mark).isEmpty(), "결과 답이 열린다");
        assertThat(answers(mark)).containsExactly(providerOf(personal));
    }


    private List<String> answers(String mark) {
        return stub().received().stream().filter(command -> command.input().contains(RESULT_ANSWER) && command.input().contains(mark))
            .map(HermesRunCommand::provider).toList();
    }
}
