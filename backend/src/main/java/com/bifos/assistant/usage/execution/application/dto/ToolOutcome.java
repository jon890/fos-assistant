package com.bifos.assistant.usage.execution.application.dto;

/**
 * 실행 트리에서 도구 하나를 부른 결과의 수다(docs/features/proactive/check-result-message/design.md 「출처 사실」).
 *
 * @param succeeded 끝난 사건의 {@code failed} 가 거짓인 수
 * @param failed 끝난 사건의 {@code failed} 가 참인 수. Control Plane 이 정책으로 막은 호출은 세지 않는다
 */
public record ToolOutcome(int succeeded, int failed) {

    /** 한 번이라도 성공했는가. */
    public boolean anySucceeded() {
        return succeeded > 0;
    }


    /** 실패만 했는가. 실패한 뒤 다시 불러 성공했으면 거짓이다. */
    public boolean onlyFailed() {
        return succeeded == 0 && failed > 0;
    }
}
