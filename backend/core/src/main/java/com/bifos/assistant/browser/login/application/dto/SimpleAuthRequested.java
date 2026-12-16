package com.bifos.assistant.browser.login.application.dto;

/**
 * 요청한 문서다.
 *
 * @param origin 요청 단추를 누른 문서의 시각
 * @param url 그 문서의 주소. 진행 기록만 갖고 응답과 로그에 넣지 않는다
 * @param frameId 요청 단추가 있던 문서의 프레임 번호
 */
public record SimpleAuthRequested(double origin, String url, String frameId) {
}
