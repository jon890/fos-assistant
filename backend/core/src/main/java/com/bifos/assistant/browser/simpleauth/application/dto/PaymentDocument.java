package com.bifos.assistant.browser.simpleauth.application.dto;

import java.time.Instant;

/**
 * 본인 정보를 넣어도 되는지 부르는 쪽이 확인한 결제 문서다.
 *
 * @param document 그 문서가 열린 시각. 값을 꺼내기 전에 지금 문서와 같은지 다시 본다
 * @param since 그 화면이 켜진 시각. 브라우저가 다시 켜지거나 화면을 다른 일에 내주면 달라져 값을 넣지 않는다
 */
public record PaymentDocument(String tab, String document, Instant since) {
}
