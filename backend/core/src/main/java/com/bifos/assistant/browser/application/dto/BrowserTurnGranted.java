package com.bifos.assistant.browser.application.dto;

/**
 * 브라우저 차례가 그 열쇠에 넘어갔다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」). 로그인 잠금이 풀려 차례를 쥔 쪽이 다시
 * 쓸 수 있게 됐을 때도 낸다. 받은 쪽이 브라우저 차례를 기다리던 하위 작업이면 {@code orchestration} 이 다시 실행을 청한다.
 *
 * @param holderKey 차례를 받은 열쇠. 뜻은 {@code BrowserTurnKeys} 가 정한다
 */
public record BrowserTurnGranted(Long userId, String holderKey) {
}
