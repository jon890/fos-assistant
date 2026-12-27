package com.bifos.assistant.usage.execution.application;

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
 * <p>줄은 카드의 조작 수와 같은 도구 완료 줄이다. 그 하위 작업이 요청자의 것인지는 부르는 쪽이 확인했다. 도구 줄의 덧붙임은 비서가 한 일의 줄과 같은 규칙({@link
 * ToolDetailPolicy#shown})으로 넣고, 판단에는 Hermes 가 적은 도구 이름(중계 도구 줄은 중계 도구)을 쓴다. 검색어와 사진 질문, 읽은 주소는 시작 줄에만 저장되어 있어 같은 호출의 시작 줄에서 읽는다. 목적은 저장할 때 이미 가렸다.
 */
@Component
@RequiredArgsConstructor
public class SubtaskSteps {

    /** 한 번에 내는 줄의 상한이다. 넘는 줄은 내지 않고 {@code truncated} 로 알린다. */
    public static final int MAX_STEPS = 300;

    private final ExecutionStepRepository steps;
    private final ToolPurposes purposes;
    private final ConnectorToolNames connectorToolNames;


    /** 그 하위 작업의 작업 과정이다. 일어난 순서다. 시각은 싣지 않고 걸린 시간만 싣는다. */
    @Transactional(readOnly = true)
    public SubtaskStepsView of(Long subtaskId) {
        List<SubtaskStepRow> rows = steps.findSteps(subtaskId, ToolDetailPolicy.STARTED_TARGET_TOOLS, MAX_STEPS + 1);
        boolean truncated = rows.size() > MAX_STEPS;
        return new SubtaskStepsView(views(truncated ? rows.subList(0, MAX_STEPS) : rows), truncated);
    }


    /**
     * 그 하위 작업의 마지막 {@code last} 줄이다. 일어난 순서다. 진행 중 카드가 최근 동작을 보인다(docs/features/agent/work-in-view/design.md 의 "최근 세 줄").
     * 앞에 줄이 더 있으면 {@code truncated} 가 참이다.
     */
    @Transactional(readOnly = true)
    public SubtaskStepsView latest(Long subtaskId, int last) {
        List<SubtaskStepRow> rows = steps.findLatestSteps(subtaskId, ToolDetailPolicy.STARTED_TARGET_TOOLS, last + 1);
        boolean truncated = rows.size() > last;
        List<SubtaskStepRow> shown = new ArrayList<>(truncated ? rows.subList(0, last) : rows);
        Collections.reverse(shown);
        return new SubtaskStepsView(views(shown), truncated);
    }


    private List<SubtaskStepView> views(List<SubtaskStepRow> shown) {
        Map<String, ConnectorToolName> connectors = connectorToolNames.namesOf(
            shown.stream().map(SubtaskStepRow::getToolName).filter(Objects::nonNull).distinct().toList());
        return shown.stream()
            .map(row -> new SubtaskStepView(
                row.getToolName(),
                row.getToolName() == null ? null : connectors.get(row.getToolName()),
                purposes.open(row.getEventId(), row.getUserId(), row.getPurpose(), row.getPurposeKeyId()).orElse(null),
                detailOf(row),
                row.getDurationMs(),
                Boolean.TRUE.equals(row.getFailed()),
                ExecutionEvent.BLOCKED_ERROR_TYPE.equals(row.getErrorType())))
            .toList();
    }


    private static String detailOf(SubtaskStepRow row) {
        String tool = row.getRecordedToolName();
        return tool != null && ToolDetailPolicy.STARTED_TARGET_TOOLS.contains(tool)
            ? ToolDetailPolicy.shown(tool, row.getStartedDetail(), false)
            : ToolDetailPolicy.shown(tool, row.getDetail(), true);
    }
}
