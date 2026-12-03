package com.bifos.assistant.browser.login.domain;

/**
 * 로그인 화면의 간편 로그인 단추 하나다(docs/features/browser/in-chat-login/design.md 의 「PR7 간편 로그인 단추 알아보기」, 설계 DECISION26).
 * 서비스 이름 목록 없이 단추 글의 모양으로 찾았다. 글은 카드 응답에만 나가고 모델, 실행 기록, 알림, 로그에는 넣지 않는다.
 *
 * @param n 그 문서의 누를 수 있는 요소 차례
 * @param label 단추 글. 40자까지다
 * @param name 글의 모양에서 떼어 낸 앞부분. 카드는 이 이름 뒤에 조사를 붙여 보인다
 */
public record ProviderButton(int n, String label, String name) {

    /** 단추 글의 상한이다. */
    public static final int LABEL_LENGTH = 40;
    /** 한 화면에서 돌려주는 단추 수의 상한이다. */
    public static final int MAX = 5;
}
