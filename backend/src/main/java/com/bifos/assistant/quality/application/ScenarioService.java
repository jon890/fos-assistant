package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.OpenedScenario;
import com.bifos.assistant.quality.application.dto.ScenarioDefinitionView;
import com.bifos.assistant.quality.application.dto.ScenarioPage;
import com.bifos.assistant.quality.application.dto.ScenarioRunView;
import com.bifos.assistant.quality.application.dto.StartedScenario;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.quality.infra.ScenarioDefinitions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * 시나리오를 고르고 시작하고 결과를 읽는다(docs/features/admin/scenario-checks/README.md 의 "관리자 API"). 관리자인지는 부르는 쪽이 먼저 확인한다.
 *
 * <p>묶음 평가와 같은 설치 단위 실행 슬롯을 쓴다. 같은 그룹의 도는 시나리오가 있으면 새로 만들지 않고 그 줄을 돌려준다.
 */
@Service
@RequiredArgsConstructor
public class ScenarioService {

    static final int PAGE_SIZE = 20;

    private final EvaluationUserService evaluationUsers;
    private final ScenarioDefinitions definitions;
    private final ScenarioRuns runs;
    private final ScenarioRunner runner;
    private final EvalCleaner cleaner;
    private final QualityRunRepository rows;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;


    public List<ScenarioDefinitionView> definitions(CurrentUser admin) {
        return definitions.all().stream()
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
    public StartedScenario start(CurrentUser admin, String scenarioId) {
        AppUser evaluation = evaluationUsers.find(admin.groupId())
            .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "prepare the evaluation user first"));
        ScenarioDefinition definition = definitions.find(scenarioId)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_SCENARIO_UNKNOWN, "no such scenario"));
        if (evaluationUsers.primaryAgent(EvaluationUserService.asCurrentUser(evaluation)).isEmpty()) {
            throw new ApiException(ErrorCode.EVALUATION_USER_NOT_READY, "finish preparing the evaluation user first");
        }
        // 비우기를 마치지 못한 지난 줄이 슬롯을 쥐었으면 먼저 다시 비워 놓게 한다
        cleaner.recleanFinished();
        OpenedScenario opened = runs.open(evaluation.id(), definition, deadline(definition), admin.id());
        if (opened.created()) {
            runner.launch(opened.run().id(), evaluation.id(), definition);
        }
        return new StartedScenario(ScenarioRunView.of(opened.run()), opened.created());
    }


    public ScenarioRunView get(CurrentUser admin, UUID publicId) {
        return ScenarioRunView.of(require(admin, publicId));
    }


    /**
     * 최근 순으로 한 쪽 읽는다.
     *
     * @param cursor 앞 쪽의 {@code nextCursor}. 처음이면 null
     */
    public ScenarioPage list(CurrentUser admin, String cursor) {
        PageRequest page = PageRequest.of(0, PAGE_SIZE + 1);
        List<QualityRun> found = cursor == null || cursor.isBlank()
            ? rows.findByGroupIdAndKindOrderByIdDesc(admin.groupId(), QualityRunKind.SCENARIO, page)
            : rows.findByGroupIdAndKindAndIdLessThanOrderByIdDesc(admin.groupId(), QualityRunKind.SCENARIO, require(admin, parse(cursor)).id(), page);
        boolean more = found.size() > PAGE_SIZE;
        List<QualityRun> shown = more ? found.subList(0, PAGE_SIZE) : found;
        return new ScenarioPage(shown.stream().map(ScenarioRunView::of).toList(), more ? shown.getLast().publicId().toString() : null);
    }


    /** 실행 마감이다. 단계마다 상한과 멈춘 turn 을 기다리는 시간을 더하고, 뜻 판정이 있는 단계는 판정 실행을 기다릴 시간을, 끝에 정리 기한을 한 번 더한다. */
    private Instant deadline(ScenarioDefinition definition) {
        Duration perStep = Duration.ofMinutes(definition.stepTimeoutMinutes()).plus(TurnDriver.STOP_GRACE);
        long judged = definition.steps().stream().filter(step -> step.expect().meaning() != null).count();
        return clock.instant().plus(perStep.multipliedBy(definition.steps().size())).plus(TurnDriver.STOP_GRACE.multipliedBy(judged))
            .plus(properties.current().slotCleanupTimeout());
    }


    private QualityRun require(CurrentUser admin, UUID publicId) {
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
}
