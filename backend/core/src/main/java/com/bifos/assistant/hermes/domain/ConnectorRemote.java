package com.bifos.assistant.hermes.domain;

import java.util.List;

/**
 * 원격 플러그인의 주소와 헤더 틀이다. 카탈로그의 {@code remote} 칸이다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
 *
 * <p>주소는 운영 목록의 값이라 문자열 표현과 로그에 넣지 않는다.
 *
 * @param url 원격 MCP 서버 주소
 * @param headers 원격 요청에 넣을 헤더. 고정값이 없으면 {@code prefix} 뒤에 칸 {@code field} 의 값을 넣는다
 */
public record ConnectorRemote(String url, List<Header> headers) {

    public ConnectorRemote {
        headers = List.copyOf(headers);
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
