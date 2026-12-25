package com.bifos.assistant.browser.login.application.dto;

/**
 * 요청한 문서다.
 *
 * @param origin 요청 단추를 누른 문서의 시각. 보냈는지 모르면 보내기 직전에 읽은 문서의 시각이다
 * @param url 그 문서의 주소. 진행 기록만 갖고 응답과 로그에 넣지 않는다
 * @param frameId 요청 단추가 있던 문서의 프레임 번호
 * @param unsure 응답을 잃어 요청이 갔는지 모르는가. 다시 누르지 않고 화면을 읽어 확인한다
 */
public record SimpleAuthRequested(double origin, String url, String frameId, boolean unsure) {
}
