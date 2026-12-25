package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;

/**
 * 그 일의 브라우저를 {@code holderKey} 가 조작할 차례가 됐다. 로그인 잠금이 풀려 다시 쓸 수 있게 됐을 때도 낸다. 받은 쪽이 브라우저를 기다리던 하위 작업이면
 * {@code orchestration} 이 다시 실행을 청한다.
 *
 * @param holderKey 조작할 쪽의 키. 비서 일이면 그 일의 키, 승인한 실행이면 승인의 키다. 뜻은 {@code BrowserTurnKeys} 가 정한다
 */
public record BrowserTurnGranted(BrowserKey browserKey, String holderKey) {
}
