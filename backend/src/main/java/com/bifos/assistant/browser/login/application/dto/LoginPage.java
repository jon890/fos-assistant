package com.bifos.assistant.browser.login.application.dto;

/**
 * 사이트 연결이 연 탭의 지금 화면이다. 칸의 값은 담지 않는다.
 *
 * @param url 최상위 문서의 지금 주소. 옮겨 간 뒤의 주소다
 * @param host 그 주소의 호스트
 * @param asksLogin 로그인 카드를 낼 화면인가({@code LoginPages} 의 판정)
 */
public record LoginPage(String url, String host, boolean asksLogin) {
}
