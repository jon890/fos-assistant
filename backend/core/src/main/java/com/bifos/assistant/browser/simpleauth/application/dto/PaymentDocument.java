package com.bifos.assistant.browser.simpleauth.application.dto;

/**
 * 본인 정보를 넣어도 되는지 부르는 쪽이 확인한 결제 문서다.
 *
 * @param document 그 문서가 열린 시각. 값을 꺼내기 전에 지금 문서와 같은지 다시 본다
 */
public record PaymentDocument(String tab, String document) {
}
