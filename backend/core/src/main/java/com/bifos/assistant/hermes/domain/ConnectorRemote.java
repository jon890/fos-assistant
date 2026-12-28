package com.bifos.assistant.hermes.domain;

import java.util.List;

/**
 * 원격 플러그인의 주소와 헤더 틀이다. 카탈로그의 {@code remote} 칸이다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
 *
 * <p>주소는 운영 목록의 값이라 문자열 표현과 로그에 넣지 않는다.
 *
 * @param url 원격 MCP 서버 주소
 * @param headers 원격 요청에 넣을 헤더. 고정값이 없으면 {@code prefix} 뒤에 칸 {@code field} 의 값을 넣는다
 * @param open 플러그인이 로그인 없는 서버라고 적었는가({@code login: none}). 적지 않았거나 읽을 수 없으면 거짓이다
 */
public record ConnectorRemote(String url, List<Header> headers, boolean open) {

    public ConnectorRemote {
        headers = List.copyOf(headers);
    }


    /** 로그인 없는 서버라고 적지 않은 원격 선언이다. */
    public ConnectorRemote(String url, List<Header> headers) {
        this(url, headers, false);
    }


    /** 헤더 하나의 틀이다. {@code field} 는 칸 key 다. */
    public record Header(String name, String prefix, String field, String value) {

        public Header(String name, String prefix, String field) {
            this(name, prefix, field, null);
        }
    }


    @Override
    public String toString() {
        return "ConnectorRemote[headers=" + headers.size() + "]";
    }
}
