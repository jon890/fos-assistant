package com.bifos.assistant.browser.login.application.dto;

/**
 * 바로 로그인에서 해 본 방식 하나와 그 결과다(docs/features/browser/in-chat-login/design.md 의 「PR9 저장한 방식으로 바로 로그인」). 부르는 쪽이 대화의
 * 알림 줄을 만든다. 값, 주소, 단추 글은 담지 않는다.
 *
 * @param provider 간편 로그인 제공자의 등록 도메인. 사이트 자체 아이디의 저장값으로 한 시도는 null 이다
 * @param providerName 간편 로그인 제공자의 이름표. 사이트 자체 아이디면 null 이다
 * @param result 그 시도의 끝
 */
public record ReloginTry(String provider, String providerName, Result result) {

    /** 시도의 끝이다. */
    public enum Result {
        /** 로그인을 마쳤다. */
        DONE,
        /** 확실히 실패해 다음 방식으로 넘어간다(틀림, 제공자의 막힘, 단추 없음). */
        NEXT,
        /** 사람이 할 단계나 끝을 확인하지 못한 화면이라 다른 방식으로 넘어가지 않고 멈췄다. */
        STOP
    }


    /** 사이트 자체 아이디의 저장값으로 한 시도다. */
    public static ReloginTry siteValues(Result result) {
        return new ReloginTry(null, null, result);
    }
}
