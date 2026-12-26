package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.responsetime.domain.ResponseKind;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeQueries;
import com.bifos.assistant.usage.responsetime.infra.projection.ToolUseRow;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 끝난 실행의 종류를 저장된 사실로 정한다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」). 대화를 지워도 실행 줄과 실행 사건은 남으므로 같은 답이 나온다.
 *
 * <p>Control Plane 이 막은 호출({@code policy_blocked})은 실제 페이지를 다루지 않았으므로 브라우저 일로 올리지 않는다. 원격 플러그인의 페이지 동작은 실행
 * 사건에 실제 도구 이름이 남지 않아 도구를 쓰는 답으로 센다.
 */
@Component
@RequiredArgsConstructor
class ResponseKinds {

    private final ResponseTimeQueries queries;


    ResponseKind of(Long executionId) {
        if (queries.countDelegations(executionId) > 0) {
            return ResponseKind.DELEGATED;
        }
        List<ToolUseRow> rows = queries.findToolUses(executionId);
        return ResponseKind.of(false, toolNames(rows), !rows.isEmpty());
    }


    /** 부른 도구의 이름이다. 막힌 호출의 시작과 끝은 빼고, 중계 도구는 실제로 부른 이름을 함께 넣는다. */
    static List<String> toolNames(List<ToolUseRow> rows) {
        Set<String> blocked = new HashSet<>();
        for (ToolUseRow row : rows) {
            if (ExecutionEvent.BLOCKED_ERROR_TYPE.equals(row.getErrorType()) && row.getToolCallId() != null) {
                blocked.add(row.getToolCallId());
            }
        }
        List<String> names = new ArrayList<>();
        for (ToolUseRow row : rows) {
            boolean isBlocked = ExecutionEvent.BLOCKED_ERROR_TYPE.equals(row.getErrorType()) || row.getToolCallId() != null && blocked.contains(row.getToolCallId());
            if (isBlocked) {
                continue;
            }
            if (row.getToolName() != null) {
                names.add(row.getToolName());
            }
            if (row.getCalledToolName() != null) {
                names.add(row.getCalledToolName());
            }
        }
        return names;
    }
}
