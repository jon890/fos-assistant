package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult.Failure;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConversationTierChoice;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비서가 하위 작업마다 고른 모델 단계가 줄에 남고, 기다렸다 시작하거나 이어 가거나 다시 할 때도 그 단계의 모델로 도는지 본다
 * (docs/features/agent/multi-task-card/design.md 의 「맡길 때 고르는 모델 단계」).
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5"})
class SubtaskModelTierTest extends SubtaskTestSupport {

    private static final String FAST = "example-fast";
    private static final String DEEP = "example-deep";
    private static final String BEST = "example-best";
    private static final String PERSONAL = "personal-sub";
    private static final String PERSONAL_PROVIDER = "personal-sub-provider";
    private static final String PERSONAL_MODEL = "personal-model";

    @Autowired
    ModelOptionsService modelOptions;

    @Autowired
    WorkDelegations works;

    @Autowired
    WorkPlanDrafts drafts;

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    ModelSettingStore settings;

    @Autowired
    GroupSettingRepository groupSettings;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    EvaluationSessions sessions;

    @Autowired
    AppUserRepository users;

    @Autowired
    ModelProviderDeclarations declarations;

    @Autowired
    HermesModelClient modelClient;

    @Autowired
    ProviderCredentialStore credentials;

    private AgentExecution origin;
    private UUID handoff;


    /** MEDIUM 과 EXTRA_HIGH 는 비워 둔다. 비서는 HIGH 로 돈다. */
    @BeforeEach
    void defineTiers() {
        define(ModelTier.INSTANT, FAST);
        define(ModelTier.HIGH, DEEP);
        define(ModelTier.PRO, BEST);
        Long conversation = originTurn().conversationId();
        ConversationTierChoice.choose(conversations, transactions, conversation, dad.id(), ModelTier.HIGH);
        origin = executions.findById(chat.send(dad, conversation, "맡길 일을 정한다", CHIEF).executionId()).orElseThrow();
        assertThat(origin.model()).as("맡기는 비서의 모델").isEqualTo(DEEP);
    }


    @AfterEach
    void clearTiers() {
        jdbc.update("UPDATE conversation SET evaluation_session = NULL WHERE id = ?", origin.conversationId());
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
        ConversationTierChoice.clear(groupSettings, transactions, dad.groupId());
    }


    @Test
    @DisplayName("단계마다 고른 낮은 단계와 높은 단계로 돌고, 비우면 비서와 같은 단계이며, 앞 단계를 기다렸다 시작해도 고른 단계다")
    void runsEachStepOnPickedTier() {
        Long work = accepted(create(List.of(picked("[쉬움]", "INSTANT"), picked("[비움]", null), picked("[판단]", "PRO", "[쉬움]")), null));

        eventually(() -> statuses(work).stream().allMatch(SubtaskStatus.SUCCEEDED::equals), "셋 모두 끝난다");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(work)).extracting(DelegatedSubtask::modelTier)
            .containsExactlyInAnyOrder(ModelTier.INSTANT, null, ModelTier.PRO);
        assertThat(modelsOf("[쉬움]")).containsExactly(FAST);
        assertThat(modelsOf("[비움]")).containsExactly(DEEP);
        assertThat(modelsOf("[판단]")).containsExactly(BEST);
    }


    @Test
    @DisplayName("빈 단계나 없는 이름을 고르면 아무 일도 시작하지 않고 고를 수 있는 단계를 담은 오류를 돌려준다")
    void refusesEmptyTierAndUnknownName() {
        long before = executions.count();
        for (String name : List.of("MEDIUM", "SUPER")) {
            WorkCreated steps = create(List.of(picked("[하나]", "INSTANT"), picked("[둘]", name)), null);
            WorkCreated single = works.createSingle(dad, origin, "single-" + UUID.randomUUID(), WORKER, "[셋] 을 한다", null, name, Map.of());
            WorkCreated plan = drafts.save(dad, origin, "plan-" + UUID.randomUUID(), plan(null, planStep("[넷]", name)));
            DelegationResult direct = delegations.delegate(dad, origin, key(origin), WORKER, "[다섯] 을 한다", name);

            assertThat(List.of(steps, single, plan)).as(name).allSatisfy(refused -> {
                assertThat(refused.refusal()).isEqualTo(Refusal.MODEL_TIER_UNAVAILABLE);
                assertThat(refused.detail()).contains("INSTANT(" + FAST + ")", "HIGH(" + DEEP + ")", "PRO(" + BEST + ")");
            });
            assertThat(direct.failure()).as(name).isEqualTo(Failure.MODEL_TIER_UNAVAILABLE);
            assertThat(direct.detail()).as(name).contains("INSTANT(" + FAST + ")");
        }
        assertThat(subtasks.count()).isZero();
        assertThat(executions.count()).isEqualTo(before);
    }


    @Test
    @DisplayName("로그인을 기다리며 멈췄다 이어 갈 때도 고른 단계로 돈다")
    void resumesAfterLoginOnPickedTier() {
        String mark = held("[로그인]");
        Long work = accepted(create(List.of(picked(mark, "INSTANT")), null));
        eventually(() -> submitted(mark), "하위 작업이 시작한다");
        DelegatedSubtask running = row(work, 0);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다린다");

        loggedIn(handoff);
        buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE);

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "로그인 뒤 끝난다");
        assertThat(modelsIn(running.runtimeSessionId())).containsExactly(FAST, FAST);
    }


    @Test
    @DisplayName("실패해 다시 시도할 때도 고른 단계로 돈다")
    void retriesOnPickedTier() {
        AtomicInteger calls = new AtomicInteger();
        stub().willAnswer(command -> result(command.sessionId(),
            command.input().contains("[재시도] 를 한다") && calls.getAndIncrement() == 0 ? "failed" : "completed", "답"));

        Long work = accepted(create(List.of(picked("[재시도]", "PRO")), null));

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "다시 해 끝난다");
        assertThat(modelsIn(row(work, 0).runtimeSessionId())).containsExactly(BEST, BEST);
    }


    @Test
    @DisplayName("replaces 로 다시 맡기며 단계를 비우면 전에 고른 단계이고, 새 단계를 주면 그 단계다")
    void replacesKeepsOrChangesTier() {
        held("[붙잡음]");
        Long work = accepted(create(List.of(picked("[처음]", "INSTANT"), picked("[붙잡음]", null)), null));
        Long target = subtasks.findByWorkIdOrderBySeqAsc(work).stream().filter(row -> store.name(row).contains("[처음]")).findFirst().orElseThrow().id();
        eventually(() -> done(target), "처음 지시가 끝난다");

        accepted(create(List.of(redo("[그대로]", null, target)), work));
        eventually(() -> submitted("[그대로]") && done(target), "단계를 비운 다시 하기가 끝난다");
        accepted(create(List.of(redo("[바꿈]", "PRO", target)), work));
        eventually(() -> submitted("[바꿈]") && done(target), "새 단계의 다시 하기가 끝난다");

        assertThat(modelsOf("[그대로]")).containsExactly(FAST);
        assertThat(modelsOf("[바꿈]")).containsExactly(BEST);
        assertThat(subtasks.findById(target).orElseThrow().modelTier()).isEqualTo(ModelTier.PRO);
        assertThat(create(List.of(redo("[안 됨]", "MEDIUM", target)), work).refusal()).isEqualTo(Refusal.MODEL_TIER_UNAVAILABLE);
        release("[붙잡음]");
    }


    @Test
    @DisplayName("전에 고른 단계가 비워진 뒤 단계를 비우고 다시 맡기면 거절하지 않고 비서와 같은 단계로 돈다")
    void replacesWithoutTierWhenStoredTierIsGone() {
        held("[붙잡음]");
        Long work = accepted(create(List.of(picked("[처음]", "INSTANT"), picked("[붙잡음]", null)), null));
        Long target = subtasks.findByWorkIdOrderBySeqAsc(work).stream().filter(row -> store.name(row).contains("[처음]")).findFirst().orElseThrow().id();
        eventually(() -> done(target), "처음 지시가 끝난다");
        ModelSetting current = settings.read(dad.groupId());
        List<ModelSetting.Stop> tiers = new ArrayList<>(current.tiers());
        tiers.set(ModelTier.INSTANT.ordinal(), ModelSetting.emptyTiers().get(ModelTier.INSTANT.ordinal()));
        settings.saveTiers(dad.groupId(), tiers, current.defaultTier());

        accepted(create(List.of(redo("[다시]", null, target)), work));
        eventually(() -> submitted("[다시]") && done(target), "다시 하기가 끝난다");

        assertThat(modelsOf("[다시]")).containsExactly(DEEP);
        assertThat(subtasks.findById(target).orElseThrow().modelTier()).isNull();
        release("[붙잡음]");
    }


    @Test
    @DisplayName("계획의 단계도 고른 단계를 남기고, 계획을 고치며 준 단계로 바뀐다")
    void planKeepsPickedTier() {
        WorkCreated saved = drafts.save(dad, origin, "plan-" + UUID.randomUUID(), plan(null, planStep("[계획]", "INSTANT")));
        assertThat(saved.accepted()).as("결과: %s", saved).isTrue();
        assertThat(row(saved.workId(), 0).modelTier()).isEqualTo(ModelTier.INSTANT);

        WorkCreated edited = drafts.save(dad, origin, "plan-" + UUID.randomUUID(),
            plan(saved.workId(), planStep("[계획]", "PRO"), planStep("[더함]", "INSTANT")));

        assertThat(edited.accepted()).as("결과: %s", edited).isTrue();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(saved.workId())).extracting(DelegatedSubtask::modelTier)
            .containsExactly(ModelTier.PRO, ModelTier.INSTANT);
    }


    @Test
    @DisplayName("예약 작업이 바로 맡긴 일도 고른 단계로 돌고, 질문을 올려 별도 일이 되면 줄에 그 단계가 남아 답한 뒤에도 같은 모델이다")
    void scheduledTurnPicksTier() {
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE WHERE id = ?", origin.id());
        origin = executions.findById(origin.id()).orElseThrow();
        CountDownLatch finish = new CountDownLatch(1);
        stub().beforeAwait(() -> await(finish));

        DelegationResult delegated = delegations.delegate(dad, origin, key(origin), WORKER, "[예약] 을 한다", "INSTANT");

        assertThat(delegated.accepted()).as("위임 결과: %s", delegated).isTrue();
        AgentExecution asked = executions.findById(delegated.executionId()).orElseThrow();
        assertThat(asked.model()).isEqualTo(FAST);
        assertThat(askOpening.ask(dad.id(), asked.id(), AskContent.of(List.of(new AskContent.Question(
            "색", "어느 색으로 할까요?", "고를 색이 둘이에요", false, List.of(), null))))).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask promoted = subtasks.findAll().getFirst();
        assertThat(promoted.modelTier()).isEqualTo(ModelTier.INSTANT);

        finish.countDown();
        eventually(() -> row(promoted.id(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");
        answers.answer(dad.id(), promoted.conversationId(), promoted.id(), asked.id(), List.of(List.of("파랑")));
        eventually(() -> row(promoted.id(), 0).status() == SubtaskStatus.SUCCEEDED, "답을 받아 끝난다");
        assertThat(modelsIn(promoted.runtimeSessionId())).containsExactly(FAST, FAST);
    }


    @Test
    @DisplayName("질문으로 올라온 일에 더한 단계는 대화가 개인 구독을 골랐어도 질문을 올린 실행의 공용 범주에서 고른 단계로 돈다")
    void stepAddedToPromotedWorkFollowsItsCategory() {
        jdbc.update("UPDATE agent_execution SET unattended = TRUE, from_unattended_work = TRUE WHERE id = ?", origin.id());
        origin = executions.findById(origin.id()).orElseThrow();
        CountDownLatch finish = new CountDownLatch(1);
        stub().beforeAwait(() -> await(finish));
        DelegationResult delegated = delegations.delegate(dad, origin, key(origin), WORKER, "[질문] 을 한다", "INSTANT");
        assertThat(askOpening.ask(dad.id(), delegated.executionId(), AskContent.of(List.of(new AskContent.Question(
            "색", "어느 색으로 할까요?", "고를 색이 둘이에요", false, List.of(), null))))).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask promoted = subtasks.findAll().getFirst();
        finish.countDown();
        eventually(() -> row(promoted.workId(), 0).status() == SubtaskStatus.PAUSED, "답을 기다린다");
        choosePersonalCategory();
        // 예약 차례는 일을 나눠 더하지 못한다. 개인 구독으로 도는 사람의 차례가 더한다
        origin = executions.findById(chat.send(dad, origin.conversationId(), "하나 더 맡긴다", CHIEF).executionId()).orElseThrow();

        accepted(create(List.of(picked("[더함]", "INSTANT")), promoted.workId()));

        eventually(() -> row(promoted.workId(), 1).status() == SubtaskStatus.SUCCEEDED, "더한 단계가 끝난다");
        assertThat(modelsOf("[더함]")).containsExactly(FAST);
        answers.answer(dad.id(), promoted.conversationId(), promoted.id(), delegated.executionId(), List.of(List.of("파랑")));
        eventually(() -> row(promoted.workId(), 0).status() == SubtaskStatus.SUCCEEDED, "답을 받아 끝난다");
    }


    @ParameterizedTest(name = "고른 단계 {0}")
    @NullSource
    @ValueSource(strings = "INSTANT")
    @DisplayName("공용으로 돌던 하위 작업은 단계를 골랐든 비웠든 멈춘 사이 대화와 부모가 개인 구독으로 바뀌어도 이어 갈 때와 다시 시도할 때 공용이다")
    void resumeKeepsSharedAccount(String tier) {
        assertResumeKeeps(false, tier, tier == null ? DEEP : FAST);
    }


    @ParameterizedTest(name = "고른 단계 {0}")
    @NullSource
    @ValueSource(strings = "INSTANT")
    @DisplayName("개인 구독으로 돌던 하위 작업은 단계를 골랐든 비웠든 멈춘 사이 대화와 부모가 공용으로 바뀌어도 이어 갈 때와 다시 시도할 때 개인 구독이다")
    void resumeKeepsPersonalAccount(String tier) {
        choosePersonalCategory();
        origin = executions.findById(chat.send(dad, origin.conversationId(), "구독으로 맡긴다", CHIEF).executionId()).orElseThrow();
        assertThat(origin.provider()).isEqualTo(PERSONAL_PROVIDER);
        assertResumeKeeps(true, tier, PERSONAL_MODEL);
    }


    @Test
    @DisplayName("개인 구독으로 돌던 하위 작업을 이어 갈 때 토큰이 없어졌으면 공용으로 돌지 않고 실패한다")
    void resumeFailsWithoutSubscription() {
        choosePersonalCategory();
        origin = executions.findById(chat.send(dad, origin.conversationId(), "구독으로 맡긴다", CHIEF).executionId()).orElseThrow();
        String mark = held("[구독 끊김]");
        Long work = accepted(create(List.of(picked(mark, "INSTANT")), null));
        String session = pauseForLogin(work, mark);
        credentials.markRemoving(dad.id(), PERSONAL);

        answerLogin();

        eventually(() -> row(work, 0).status() == SubtaskStatus.FAILED, "공용으로 바꾸지 않고 실패한다");
        assertThat(modelsIn(session)).containsExactly(PERSONAL_MODEL);
    }


    /** 멈춘 사이 대화의 선택과 맡긴 실행의 줄을 반대 계정으로 바꾼다. 둘 가운데 하나를 따르면 다른 계정으로 돈다. */
    private void assertResumeKeeps(boolean personal, String tier, String model) {
        String mark = held("[계정 유지]");
        Long work = accepted(create(List.of(picked(mark, tier)), null));
        String session = pauseForLogin(work, mark);
        if (personal) {
            ConversationTierChoice.choose(conversations, transactions, origin.conversationId(), dad.id(), ModelTier.HIGH);
        } else {
            choosePersonalCategory();
        }
        jdbc.update("UPDATE agent_execution SET provider = ?, quota_scope = ? WHERE id = ?",
            personal ? "example-provider" : PERSONAL_PROVIDER, personal ? "SHARED" : "PERSONAL", origin.id());
        AtomicInteger calls = new AtomicInteger();
        stub().willAnswer(command -> result(command.sessionId(),
            session.equals(command.sessionId()) && calls.getAndIncrement() == 0 ? "failed" : "completed", "답"));

        answerLogin();

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "한 번 실패한 뒤 다시 해 끝난다");
        assertThat(modelsIn(session)).containsExactly(model, model, model);
    }


    private String pauseForLogin(Long work, String mark) {
        eventually(() -> submitted(mark), "하위 작업이 시작한다");
        DelegatedSubtask running = row(work, 0);
        handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다린다");
        return running.runtimeSessionId();
    }


    private void answerLogin() {
        loggedIn(handoff);
        buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE);
    }


    @Test
    @DisplayName("평가가 모델을 고정한 대화는 고른 단계 대신 고정한 모델로 돈다")
    void pinnedConversationIgnoresPickedTier() {
        // 자리는 평가 전용 사용자의 대화에만 적히므로 적는 동안만 표시한다
        transactions.executeWithoutResult(status -> users.markEvaluation(dad.id(), Instant.now()));
        sessions.hold(origin.conversationId(), UUID.randomUUID(), Instant.now(), ModelChoice.of("example-provider", "pinned-model", null));
        jdbc.update("UPDATE app_user SET evaluation = FALSE WHERE id = ?", dad.id());

        Long work = accepted(create(List.of(picked("[평가]", "INSTANT")), null));

        eventually(() -> row(work, 0).status() == SubtaskStatus.SUCCEEDED, "평가 대화가 맡긴 일이 끝난다");
        assertThat(modelsOf("[평가]")).containsExactly("pinned-model");
    }


    @Test
    @DisplayName("하위 작업 안에서 다른 에이전트에게 바로 맡길 때도 고른 단계로 돌고, 비우면 맡긴 하위 작업의 단계다")
    void delegatesInsideSubtaskOnPickedTier() {
        String mark = held("[안에서]");
        Long work = accepted(create(List.of(picked(mark, "INSTANT")), null));
        eventually(() -> submitted(mark), "하위 작업이 시작한다");
        AgentExecution inside = executions.findById(row(work, 0).currentExecutionId()).orElseThrow();

        assertThat(delegations.delegate(dad, inside, key(inside), WORKER, "[고름] 을 한다", "PRO").accepted()).isTrue();
        assertThat(delegations.delegate(dad, inside, key(inside), WORKER, "[따름] 을 한다", null).accepted()).isTrue();

        assertThat(modelsOf("[고름]")).containsExactly(BEST);
        assertThat(modelsOf("[따름]")).containsExactly(FAST);
        release(mark);
    }


    private void define(ModelTier tier, String model) {
        ConversationTierChoice.define(settings, dad.groupId(), tier, ModelChoice.of("example-provider", model, null));
    }


    /** 이 대화가 INSTANT 에 다른 모델을 둔 개인 구독 범주를 고르게 한다. */
    private void choosePersonalCategory() {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(PERSONAL, "개인 구독", "개인 구독 이름", PERSONAL_PROVIDER,
            List.of(new ModelProviderDeclaration.Model(PERSONAL_MODEL, "Personal", List.of())), List.of(), true,
            new ModelProviderDeclaration.Credential("^x$", 365, 30, "만드는 방법", List.of("안내")));
        doReturn(Optional.of(declaration)).when(declarations).find(PERSONAL);
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        HermesModelCatalog catalog = new HermesModelCatalog("example-provider", DEEP,
            List.of(new HermesModelCatalog.Provider(PERSONAL_PROVIDER, "개인 구독", List.of(PERSONAL_MODEL), Map.of())));
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(catalog);
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(catalog);
        // 앞에서 읽은 목록이 캐시에 남아 있으면 맡은 에이전트가 개인 구독을 쓸 수 없다고 본다
        modelOptions.invalidate(worker);
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(ModelTier.INSTANT.ordinal(), new ModelSetting.Stop(ModelTier.INSTANT, null, PERSONAL_MODEL, null));
        settings.update(dad.groupId(), current -> current.withPersonal(PERSONAL, new ModelSetting.PersonalCategory(true, tiers)));
        credentials.put(dad.id(), ProviderCredential.saved(PERSONAL, 1L, "sealed", "sk-a", Instant.now(), "r1"));
        assertThat(transactions.<Integer>execute(status -> conversations.chooseModelIfActive(
            origin.conversationId(), dad.id(), ModelSelectionMode.TIER, ModelTier.INSTANT, PERSONAL))).isEqualTo(1);
    }


    private boolean done(Long subtaskId) {
        return subtasks.findById(subtaskId).orElseThrow().status() == SubtaskStatus.SUCCEEDED;
    }


    private List<String> modelsOf(String mark) {
        return stub().received().stream()
            .filter(command -> instructionOf(command.input()).contains(mark) && !command.input().contains(RESULT_ANSWER))
            .map(HermesRunCommand::model).toList();
    }


    private List<String> modelsIn(String session) {
        return stub().received().stream().filter(command -> session.equals(command.sessionId())).map(HermesRunCommand::model).toList();
    }


    private WorkCreated create(List<WorkStep> steps, Long workId) {
        return works.create(dad, origin, "tier-" + UUID.randomUUID(), steps, workId, null, Map.of());
    }


    private static Long accepted(WorkCreated created) {
        assertThat(created.accepted()).as("결과: %s", created).isTrue();
        return created.workId();
    }


    private static WorkStep picked(String mark, String tier, String... after) {
        return new WorkStep(mark, mark + " 이름", WORKER, mark + " 를 한다", List.of(after), List.of(), null, null, List.of(), tier);
    }


    private static WorkStep redo(String mark, String tier, Long subtaskId) {
        return new WorkStep(mark, mark + " 이름", WORKER, mark + " 를 한다", List.of(), List.of(), subtaskId, null, List.of(), tier);
    }


    private static PlanDraft plan(Long workId, PlanStep... steps) {
        return new PlanDraft(List.of(steps), List.of(), List.of(), workId, null);
    }


    private static PlanStep planStep(String mark, String tier) {
        return new PlanStep(mark, mark + " 이름", mark + " 를 찾는다", WORKER, mark + " 를 한다", List.of(), null, List.of(), tier);
    }


    private static DelegationKey key(AgentExecution origin) {
        return DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
    }
}
