package com.bifos.assistant.orchestration.trace.application.dto;

import com.bifos.assistant.usage.execution.domain.ModelTraceFacts;
import java.time.Instant;

/**
 * plugin 이 보낸 모델 왕복이나 턴 종료 표식 하나에서 서명을 확인한 값이다(hermes/plugins/fos-ctx/README.md 「모델 왕복을 보낸다」).
 *
 * @param rootSessionId 서명을 확인한 루트 session
 * @param startedAt 왕복이 시작한 시각. 종료 표식은 그 턴을 처음 본 시각이다. 실행을 찾는 데 쓴다
 * @param facts 실행 사건 줄에 적을 값
 */
public record ModelTraceRecord(String rootSessionId, Instant startedAt, ModelTraceFacts facts) {

    /** 모델을 부른 실제 session 이다. */
    public String sessionId() {
        return facts.sessionId();
    }
}
