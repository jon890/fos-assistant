package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.JudgedConversation;
import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.quality.application.dto.OpenedEval;
import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.application.dto.EvalBundleView;
import com.bifos.assistant.quality.application.dto.EvalMessageView;
import com.bifos.assistant.quality.application.dto.EvalModelPin;
import com.bifos.assistant.quality.application.dto.EvalPage;
import com.bifos.assistant.quality.application.dto.EvalView;
import com.bifos.assistant.quality.application.dto.StartedEval;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalStartKey;
import com.bifos.assistant.quality.application.dto.OpenedScenario;
import com.bifos.assistant.quality.application.dto.ScenarioDefinitionView;
import com.bifos.assistant.quality.application.dto.ScenarioPage;
import com.bifos.assistant.quality.application.dto.ScenarioRunView;
import com.bifos.assistant.quality.application.dto.StartedScenario;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.infra.ScenarioDefinitions;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.application.dto.SelfJudgeView;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 묶음 평가와 시나리오를 시작하고 읽는다(docs/features/admin/agent-quality/design.md 의 「평가 실행 API」, docs/features/admin/scenario-checks/flow.md 의
 * "관리자 API"). 관리자인지는 부르는 쪽이 먼저 확인한다.
 *
 * <p>설치 전체에서 실행 슬롯을 쥔 평가나 시나리오는 하나다. 같은 그룹에서 같은 종류가 돌고 있으면 새로 만들지 않고 그 줄을 돌려준다.
 */
@Service
@RequiredArgsConstructor
public class EvalService {

    static final int PAGE_SIZE = 20;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final EvaluationUserService evaluationUsers;
    private final EvalBundles bundles;
    private final EvalRuns runs;
    private final EvalRunner runner;
    private final EvalCleaner cleaner;
    private final EvalRunStore rows;
    private final ModelTierService modelTiers;
    private final ChatService chat;
    private final EvalObservations observations;
    private final ExpectItems expectItems;
    private final Environment environment;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;
    private final ScenarioDefinitions scenarioDefinitions;
    private final ScenarioRunner scenarioRunner;


    public List<EvalBundleView> bundles(CurrentUser admin) {
        return bundles.all().stream()
            .map(bundle -> new EvalBundleView(bundle.id(), bundle.title(), bundle.questions().size(), bundle.timeoutMinutes()))
            .toList();
    }


    /**
     * 평가를 시작한다. 새로 만든 줄이면 요청 밖에서 문항을 차례로 돌린다.
     *
     * @param bundleIds 고른 묶음. 비면 전체
     * @param tier 고른 모델 단계. 없으면 평가 사용자에게 걸리는 기본 단계(사용자 기본, 없으면 그룹 기본)를 풀어 결과에 적는다
     * @param model 고정할 모델. 있으면 단계를 쓰지 않고 문항 대화의 모든 실행이 이 provider 와 모델로 돈다. provider 와 모델이 모두 있어야 하고
     * 단계와 함께 줄 수 없다
     * @throws ApiException 평가 사용자가 없으면 {@code EVALUATION_USER_MISSING}, 기본 에이전트가 없으면 {@code EVALUATION_USER_NOT_READY}, 모르는 묶음이면
     * {@code QUALITY_EVAL_BUNDLE_UNKNOWN}, 모델과 단계를 함께 주거나 모델의 provider 와 모델 가운데 하나가 비면 {@code VALIDATION_FAILED}, 다른 그룹의 실행이나 비우기를 마치지 못한 실행이 실행 슬롯을 쥐었으면 {@code QUALITY_RUN_BUSY}
     */
    public StartedEval start(CurrentUser admin, List<String> bundleIds, ModelTier tier) {
        return start(admin, bundleIds, tier, null);
    }


    public StartedEval start(CurrentUser admin, List<String> bundleIds, ModelTier tier, EvalModelPin pin) {
        return start(admin, bundleIds, tier, pin, null);
    }


    public StartedEval start(CurrentUser admin, List<String> bundleIds, ModelTier tier, EvalModelPin pin, UUID requestId) {
        EvalStartKey key = requestId == null ? null : startKey(admin, requestId, bundleIds, tier, pin);
        if (key != null) {
            Optional<QualityRun> previous = runs.started(key);
            if (previous.isPresent()) {
                return new StartedEval(EvalView.of(previous.get()), false);
            }
        }
        ModelChoice model = pin == null ? null : ModelChoice.of(pin.provider(), pin.model(), pin.reasoningEffort());
        if (model != null && (tier != null || model.usesDefaultModel())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a pinned model needs provider and model and no tier");
        }
        AppUser evaluation = evaluationUsers.find(admin.groupId())
            .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "prepare the evaluation user first"));
        List<EvalBundle> chosen = chosen(bundleIds);
        CurrentUser user = EvaluationUserService.asCurrentUser(evaluation);
        if (evaluationUsers.primaryAgent(user).isEmpty()) {
            // 기본 에이전트가 없으면 문항을 하나도 보내지 못한다. 줄을 만들지 않고 준비부터 하게 한다.
            throw new ApiException(ErrorCode.EVALUATION_USER_NOT_READY, "finish preparing the evaluation user first");
        }
        String usedTier = model != null ? null : tier != null ? tier.name() : defaultTier(user);
        PinnedModel pinned = model == null ? null : new PinnedModel(model.provider(), model.model(), model.reasoningEffort());
        int itemCount = chosen.stream().mapToInt(bundle -> bundle.questions().size()).sum();
        // 비우기를 마치지 못한 지난 줄이 실행 슬롯을 쥐고 있으면 먼저 다시 비운다. 비우면 슬롯을 놓아 이 요청이 새 줄을 만든다
        cleaner.recleanFinished();
        List<String> chosenIds = chosen.stream().map(EvalBundle::id).toList();
        Instant until = deadline(chosen);
        OpenedEval opened = key == null ? runs.open(evaluation.id(), chosenIds, usedTier, pinned, itemCount, until)
            : runs.open(evaluation.id(), chosenIds, usedTier, pinned, itemCount, until, key);
        if (opened.created()) {
            runner.launch(opened.run().id(), evaluation.id(), chosen, tier, model);
        }
        return new StartedEval(EvalView.of(opened.run()), opened.created());
    }


    /** 원래 요청 본문의 조건만 지문으로 남겨 현재 기본 모델이나 묶음 파일이 달라져도 앞 접수를 확인한다. */
    private static EvalStartKey startKey(CurrentUser admin, UUID id, List<String> bundleIds, ModelTier tier, EvalModelPin pin) {
        List<String> ids = bundleIds == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(bundleIds));
        String fingerprint = Sha256.hex(JSON.writeValueAsString(new StartArguments(ids, tier, pin)));
        return new EvalStartKey(admin.groupId(), admin.id(), id, fingerprint);
    }


    private record StartArguments(List<String> bundles, ModelTier tier, EvalModelPin model) {
    }


    public EvalView startReceipt(CurrentUser admin, UUID requestId) {
        return EvalView.of(runs.startReceipt(admin.groupId(), admin.id(), requestId));
    }


    public EvalView get(CurrentUser admin, UUID publicId) {
        return EvalView.of(require(admin, publicId));
    }


    /**
     * 최근 순으로 한 쪽 읽는다.
     *
     * @param cursor 앞 쪽의 {@code nextCursor}. 처음이면 null
     */
    public EvalPage list(CurrentUser admin, String cursor) {
        int page = PAGE_SIZE + 1;
        List<QualityRun> found = cursor == null || cursor.isBlank()
            ? rows.findRecent(admin.groupId(), QualityRunKind.EVAL, page)
            : rows.findRecentBefore(admin.groupId(), QualityRunKind.EVAL, require(admin, parse(cursor)).id(), page);
        boolean more = found.size() > PAGE_SIZE;
        List<QualityRun> shown = more ? found.subList(0, PAGE_SIZE) : found;
        return new EvalPage(shown.stream().map(EvalView::of).toList(), more ? shown.getLast().publicId().toString() : null);
    }


    /**
     * 평가 전용 사용자의 대화 메시지를 읽는다. 남겨 둔 실패 대화와 사람 비교 문항의 답을 관리자가 본다. 다른 사용자의 대화는 없는 것과 같다.
     *
     * @throws ApiException {@code CONVERSATION_NOT_FOUND}
     */
    public List<EvalMessageView> messages(CurrentUser admin, UUID conversationPublicId) {
        AppUser evaluation = evaluationUsers.find(admin.groupId())
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "no such conversation"));
        CurrentUser user = EvaluationUserService.asCurrentUser(evaluation);
        Conversation conversation = chat.conversationOf(user, conversationPublicId);
        List<EvalMessageView> views = new ArrayList<>();
        for (ChatMessage message : chat.history(user, conversation.id(), MessageCursor.ALL).messages()) {
            // 사용자 화면과 같이 답 본문의 Hermes 그림 경로를 가린다.
            String content = message.role() == MessageRole.ASSISTANT ? MediaPathMask.strip(message.content()) : message.content();
            views.add(new EvalMessageView(message.role().name(), content, message.executionId(), message.createdAt()));
        }
        return views;
    }


    private List<EvalBundle> chosen(List<String> bundleIds) {
        if (bundleIds == null || bundleIds.isEmpty()) {
            return bundles.all();
        }
        List<EvalBundle> chosen = new ArrayList<>();
        for (String id : new LinkedHashSet<>(bundleIds)) {
            chosen.add(bundles.find(id).orElseThrow(() -> new ApiException(ErrorCode.QUALITY_EVAL_BUNDLE_UNKNOWN, "no such eval bundle")));
        }
        return chosen;
    }


    /** 실행 마감이다. 문항마다 상한과 멈춘 turn 을 기다리는 시간, 금액 확정을 기다리는 시간을 더하고 정리 기한을 한 번 더한다. */
    private Instant deadline(List<EvalBundle> chosen) {
        QualityProperties current = properties.current();
        Duration total = current.slotCleanupTimeout();
        for (EvalBundle bundle : chosen) {
            Duration perQuestion = Optional.ofNullable(current.evalTimeoutOverride()).orElse(Duration.ofMinutes(bundle.timeoutMinutes()));
            total = total.plus(perQuestion.plus(TurnDriver.STOP_GRACE).plus(EvalRunner.COST_WAIT).multipliedBy(bundle.questions().size()));
        }
        return clock.instant().plus(total);
    }


    /** 고르지 않았을 때 평가 사용자에게 걸리는 기본 단계다. 정해지지 않았으면 null 이다. */
    private String defaultTier(CurrentUser evaluation) {
        return evaluationUsers.primaryAgent(evaluation)
            .map(agent -> modelTiers.detachedChoice(evaluation, agent).tier())
            .map(ModelTier::name)
            .orElse(null);
    }


    private QualityRun require(CurrentUser admin, UUID publicId) {
        return rows.findByPublicId(publicId)
            .filter(run -> run.groupId().equals(admin.groupId()) && run.kind() == QualityRunKind.EVAL)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval"));
    }


    public List<ScenarioDefinitionView> scenarios(CurrentUser admin) {
        return scenarioDefinitions.all().stream()
            .map(definition -> new ScenarioDefinitionView(definition.id(), definition.title(), definition.version(), definition.steps().size(),
                definition.stable()))
            .toList();
    }


    /**
     * 시나리오 하나를 시작한다. 새로 만든 줄이면 요청 밖에서 단계를 돌린다.
     *
     * @throws ApiException 평가 사용자가 없으면 {@code EVALUATION_USER_MISSING}, 기본 에이전트가 없으면 {@code EVALUATION_USER_NOT_READY}, 모르는 시나리오면
     * {@code QUALITY_SCENARIO_UNKNOWN}, 다른 실행이 슬롯을 쥐었으면 {@code QUALITY_RUN_BUSY}
     */
    public StartedScenario startScenario(CurrentUser admin, String scenarioId) {
        AppUser evaluation = evaluationUsers.find(admin.groupId())
            .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "prepare the evaluation user first"));
        ScenarioDefinition definition = scenarioDefinitions.find(scenarioId)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_SCENARIO_UNKNOWN, "no such scenario"));
        if (evaluationUsers.primaryAgent(EvaluationUserService.asCurrentUser(evaluation)).isEmpty()) {
            throw new ApiException(ErrorCode.EVALUATION_USER_NOT_READY, "finish preparing the evaluation user first");
        }
        // 비우기를 마치지 못한 지난 줄이 슬롯을 쥐었으면 먼저 다시 비워 놓게 한다
        cleaner.recleanFinished();
        OpenedScenario opened = runs.openScenario(evaluation.id(), definition, scenarioDeadline(definition));
        if (opened.created()) {
            scenarioRunner.launch(opened.run().id(), evaluation.id(), definition);
        }
        return new StartedScenario(ScenarioRunView.of(opened.run()), opened.created());
    }


    public ScenarioRunView scenarioRun(CurrentUser admin, UUID publicId) {
        return ScenarioRunView.of(requireScenario(admin, publicId));
    }


    /**
     * 최근 순으로 한 쪽 읽는다.
     *
     * @param cursor 앞 쪽의 {@code nextCursor}. 처음이면 null
     */
    public ScenarioPage scenarioRuns(CurrentUser admin, String cursor) {
        int page = PAGE_SIZE + 1;
        List<QualityRun> found = cursor == null || cursor.isBlank()
            ? rows.findRecent(admin.groupId(), QualityRunKind.SCENARIO, page)
            : rows.findRecentBefore(admin.groupId(), QualityRunKind.SCENARIO, requireScenario(admin, parse(cursor)).id(), page);
        boolean more = found.size() > PAGE_SIZE;
        List<QualityRun> shown = more ? found.subList(0, PAGE_SIZE) : found;
        return new ScenarioPage(shown.stream().map(ScenarioRunView::of).toList(), more ? shown.getLast().publicId().toString() : null);
    }


    /** 실행 마감이다. 단계마다 상한과 멈춘 turn 을 기다리는 시간을 더하고, 뜻 판정이 있는 단계는 판정 실행을 기다릴 시간을, 끝에 정리 기한을 한 번 더한다. */
    private Instant scenarioDeadline(ScenarioDefinition definition) {
        Duration perStep = Duration.ofMinutes(definition.stepTimeoutMinutes()).plus(TurnDriver.STOP_GRACE);
        long judged = definition.steps().stream().filter(step -> step.expect().meaning() != null).count();
        return clock.instant().plus(perStep.multipliedBy(definition.steps().size())).plus(TurnDriver.STOP_GRACE.multipliedBy(judged))
            .plus(properties.current().slotCleanupTimeout());
    }


    private QualityRun requireScenario(CurrentUser admin, UUID publicId) {
        return rows.findByPublicId(publicId)
            .filter(run -> run.groupId().equals(admin.groupId()) && run.kind() == QualityRunKind.SCENARIO)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_SCENARIO_RUN_NOT_FOUND, "no such scenario run"));
    }


    private static UUID parse(String cursor) {
        try {
            return UUID.fromString(cursor);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "invalid cursor");
        }
    }


    /**
     * 이 설치에서 본인 대화 판정이 열려 있는가. 설정 {@code assistant.quality.self-judge.enabled} 이고 운영 기본값은 꺼짐이다.
     * 꺼져 있으면 경로가 없는 것처럼 답한다.
     */
    public boolean selfJudgeEnabled() {
        return environment.getProperty("assistant.quality.self-judge.enabled", Boolean.class, false);
    }


    /**
     * 부른 사람의 대화 하나를 묶음 평가와 같은 판정기로 판정한다. 로컬 실제 검증에서 사람 계정으로 돈 대화를 판정할 때 쓴다.
     * 평가 실행기와 달리 대화를 보내지 않고, 대화나 카드, 프로필을 지우거나 되돌리지 않는다. 다른 사용자의 대화 번호는 대화를 찾지 못한 것으로 거절한다.
     * 계약과 까닭은 {@code docs/features/admin/agent-quality/design.md} 의 「본인 대화 판정」 이 갖는다.
     *
     * @param expect 묶음 파일 문항의 기대. 읽지 못했으면 null 이고 400 이다
     * @param since 저장한 로그인의 변화를 볼 기준 시각. 사람 단계를 시작하기 전에 잰 시각을 준다
     */
    public SelfJudgeView selfJudge(CurrentUser user, UUID conversationPublicId, Instant since, EvalExpect expect) {
        if (expect == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "expect is not a valid eval expectation");
        }
        String problem = expectItems.problem(expect, Set.of(ExpectKeys.LOGIN_CARD, ExpectKeys.SAVED_LOGIN, ExpectKeys.SAVED_KINDS, ExpectKeys.FOLLOW_UPS_LEFT));
        if (problem != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "expect " + problem);
        }
        if (expect.has(ExpectKeys.SAVED_LOGIN) && since == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "since is required for savedLogin");
        }
        if (expect.has(ExpectKeys.SAVED_KINDS) && expect.get(ExpectKeys.SAVED_KINDS).item() != null) {
            // 사람이 돈 대화에는 준비한 기억이 없다
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "savedKinds item needs prepared memories");
        }
        Conversation conversation = chat.conversationOf(user, conversationPublicId);
        // 사람이 보낸 대화라 차례 경계를 모른다. 도구와 마지막 차례 기대 모두 대화 전체를 본다
        EvalVerdict verdict = expectItems.judge(expect, observations.open(JudgedConversation.whole(user, conversation.id(), conversationPublicId, since)));
        return new SelfJudgeView(verdict.passed(), verdict.failures());
    }
}
