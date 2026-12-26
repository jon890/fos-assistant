package com.bifos.assistant.browser.login.application.dto;

/**
 * 간편인증 화면의 켜고 끄는 칸 하나다. 무엇이 필수 동의인지는 비서가 이름표와 화면을 보고 정한다.
 *
 * @param id 비서가 도구 인자 {@code agree} 로 돌려주는 번호. 체크 칸은 요소 서명으로, 라디오는 브라우저 서비스가 이름과 둘레의 글로 만들어 화면을 다시 읽어도 같다
 * @param label 짧게 자른 이름표. 사이트가 쓴 글이다
 */
public record SimpleAuthToggle(String id, String label) {
}
