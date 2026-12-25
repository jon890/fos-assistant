package com.bifos.assistant.orchestration.work.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import java.util.List;

/**
 * 맡긴 답이 일 하나를 기다린 결과다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」, ADR-20261121 / delegate-wait 의 개정).
 *
 * @param lines 기다린 뒤 다시 읽은 줄. 결과는 {@code delivered} 일 때만 싣는다
 * @param waited 기다림의 대상이었는가. 상한이 0 이거나 맡은 에이전트 가운데 맡긴 답과 같은 profile 이 있으면 거짓이다
 * @param ended 모든 하위 작업이 끝 상태다
 * @param needsPerson 사람 손이나 브라우저 차례를 기다리는 하위 작업이 있다
 * @param delivered 이 도구 호출이 일의 결과를 받아 갔다. 결과 답 자동 turn 이 열리지 않는다
 */
public record WorkWait(List<WorkLine> lines, boolean waited, boolean ended, boolean needsPerson, boolean delivered) {

    public WorkWait {
        lines = List.copyOf(lines);
    }
}
