package com.bifos.assistant.shared.contract;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 플러그인 연결 영역({@code connectors})에 속한 경로인지 판정한다. core 와 app 의 응답 검사 도우미가 함께 쓴다.
 *
 * <p>접두는 {@code contracts/README.md} 의 경로 표를 따르고 경로 조각 단위로 비교한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorsArea {

    private static final List<String> PREFIXES = List.of("/api/v1/connections", "/api/v1/connector-actions",
        "/api/v1/connector-grants", "/api/v1/connectors", "/api/v1/file-sends", "/api/v1/product-offers");


    public static boolean contains(String uri) {
        return PREFIXES.stream().anyMatch(prefix -> uri.equals(prefix) || uri.startsWith(prefix + "/"));
    }
}
