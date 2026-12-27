package com.bifos.assistant.connector.connection.application.dto;

import java.util.List;

/**
 * 연결을 해제한 뒤 그 서비스의 로그인이 비서 쪽에 남았는지다. 해제는 로그인을 지우지 않는다.
 *
 * @param siteNames {@code REMAINS} 일 때 「저장한 로그인」 목록에 보이는 사이트 이름. 그 밖에는 비어 있다. 아이디와 비밀번호, 쿠키는 담지 않는다
 */
public record RemainingBrowserLogin(Status status, List<String> siteNames) {

    public static final RemainingBrowserLogin NONE = new RemainingBrowserLogin(Status.NONE, List.of());
    public static final RemainingBrowserLogin UNKNOWN = new RemainingBrowserLogin(Status.UNKNOWN, List.of());


    public RemainingBrowserLogin {
        siteNames = List.copyOf(siteNames);
    }


    public static RemainingBrowserLogin remains(List<String> siteNames) {
        return new RemainingBrowserLogin(Status.REMAINS, siteNames);
    }


    /** 남았는지의 판정이다. */
    public enum Status {
        /** 저장한 로그인이 남았다. */
        REMAINS,
        /** 저장한 로그인도 비서 브라우저도 없다. */
        NONE,
        /** 브라우저가 있어 로그인이 남았을 수 있거나, 그 서비스의 사이트를 알 수 없다. */
        UNKNOWN
    }
}
