package com.bifos.assistant.worklog.application.dto;

import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import java.util.Objects;

/**
 * 작업 기록에 쓸 줄 하나다.
 *
 * @param context 실행 맥락
 * @param kind 종류
 * @param target 대상 서비스나 사이트
 * @param summary 사람 말 한 줄. 인자에서 온 것을 넣지 않는다(설계 open-agent-tools DECISION2)
 * @param sourceKey 같은 동작을 두 번 쓰지 않게 하는 키. 사용자마다 유일하다
 * @param raw ADR-047 의 가림을 거친 인자 원문. 비밀값 줄은 null 이다
 */
public record WorkLogEntry(WorkLogContext context, WorkLogKind kind, String target, String summary, String sourceKey, String raw) {

    public WorkLogEntry {
        Objects.requireNonNull(context, "work log context");
        Objects.requireNonNull(kind, "work log kind");
        Objects.requireNonNull(target, "work log target");
        Objects.requireNonNull(summary, "work log summary");
        Objects.requireNonNull(sourceKey, "work log source key");
    }
}
