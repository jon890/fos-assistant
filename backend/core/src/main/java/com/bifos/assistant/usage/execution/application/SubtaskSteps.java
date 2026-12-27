package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepView;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepsView;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.ToolDetailPolicy;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionStepRepository;
import com.bifos.assistant.usage.execution.infra.projection.SubtaskStepRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 하위 작업의 작업 과정을 읽는다. 큰 작업 카드의 「작업 과정 보기」 가 펼치는 줄이다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」,
 * 스펙 DECISION38, DECISION58).
 *
 * <p>줄은 카드의 조작 수와 같은 도구 완료 줄이다. 그 하위 작업이 요청자의 것인지는 부르는 쪽이 확인했다. 도구 줄의 덧붙임은 실행 기록 화면과 같은 규칙({@link
 * ToolDetailPolicy})으로 넣고, 판단에는 실행 기록 화면처럼 Hermes 가 적은 도구 이름(중계 도구 줄은 중계 도구)을 쓴다. 그리고 결과 보기의 서버 가림(스펙 DECISION57)과 같게 개인 식별 값 형식을 가린다. 목적은 저장할 때 이미 가렸다.
 */
@Component
@RequiredArgsConstructor
public class SubtaskSteps {

    /** 한 번에 내는 줄의 상한이다. 넘는 줄은 내지 않고 {@code truncated} 로 알린다. */
    public static final int MAX_STEPS = 300;

    private final ExecutionStepRepository steps;
    private final ToolPurposes purposes;
    private final ConnectorToolNames connectorToolNames;


    /** 그 하위 작업의 작업 과정이다. 일어난 순서다. 시각은 싣지 않는다. 화면은 순서와 목적만 보인다. */
    @Transactional(readOnly = true)
    public SubtaskStepsView of(CurrentUser viewer, Long subtaskId) {
        List<SubtaskStepRow> rows = steps.findSteps(subtaskId, MAX_STEPS + 1);
        boolean truncated = rows.size() > MAX_STEPS;
        return new SubtaskStepsView(views(viewer, truncated ? rows.subList(0, MAX_STEPS) : rows), truncated);
    }


    /**
     * 그 하위 작업의 마지막 {@code last} 줄이다. 일어난 순서다. 진행 중 카드가 최근 동작을 보인다(docs/features/agent/work-in-view/design.md 의 "최근 세 줄").
     * 앞에 줄이 더 있으면 {@code truncated} 가 참이다.
     */
    @Transactional(readOnly = true)
    public SubtaskStepsView latest(CurrentUser viewer, Long subtaskId, int last) {
        List<SubtaskStepRow> rows = steps.findLatestSteps(subtaskId, last + 1);
        boolean truncated = rows.size() > last;
        List<SubtaskStepRow> shown = new ArrayList<>(truncated ? rows.subList(0, last) : rows);
        Collections.reverse(shown);
        return new SubtaskStepsView(views(viewer, shown), truncated);
    }


    private List<SubtaskStepView> views(CurrentUser viewer, List<SubtaskStepRow> shown) {
        Map<String, ConnectorToolName> connectors = connectorToolNames.namesOf(
            shown.stream().map(SubtaskStepRow::getToolName).filter(Objects::nonNull).distinct().toList());
        return shown.stream()
            .map(row -> new SubtaskStepView(
                row.getToolName(),
                row.getToolName() == null ? null : connectors.get(row.getToolName()),
                purposes.open(row.getEventId(), row.getUserId(), row.getPurpose(), row.getPurposeKeyId()).orElse(null),
                ToolDetailPolicy.visibleTo(viewer, row.getRecordedToolName(), true) ? PersonalDataPatterns.mask(row.getDetail()) : null,
                Boolean.TRUE.equals(row.getFailed()),
                ExecutionEvent.BLOCKED_ERROR_TYPE.equals(row.getErrorType())))
            .toList();
    }
}
