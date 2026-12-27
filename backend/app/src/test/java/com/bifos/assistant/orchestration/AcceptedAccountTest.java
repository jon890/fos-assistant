package com.bifos.assistant.orchestration;

import static com.bifos.assistant.testsupport.PersonalAccountChoice.CATEGORY;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.PERSONAL_PROVIDER;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.SHARED_PROVIDER;
import static com.bifos.assistant.testsupport.PersonalAccountChoice.providerOf;
import static org.assertj.core.api.Assertions.assertThat;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
    @DisplayName("자기 구독으로 시작한 계획에서 공유 에이전트가 맡은 단계만 공용으로 돌고, 줄에는 같은 계정을 적는다")
    void sharedAgentStepRunsOnSharedAccount() {
        originOn(true);
        jdbc.update("UPDATE agent SET visibility = 'GROUP' WHERE id = ?", worker.id());
        Long work = plan(planStep("a", "[공유 단계]", WORKER), planStep("b", "[내 단계]", CHIEF));

        start(work);

        assertAccepted(work, true);
        eventually(() -> statuses(work).stream().allMatch(SubtaskStatus.SUCCEEDED::equals), "두 단계가 끝난다");
        assertThat(providersOf("[공유 단계]")).containsExactly(SHARED_PROVIDER);
        assertThat(providersOf("[내 단계]")).containsExactly(PERSONAL_PROVIDER);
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
