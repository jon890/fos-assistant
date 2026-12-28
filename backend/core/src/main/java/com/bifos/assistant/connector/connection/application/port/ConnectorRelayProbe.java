package com.bifos.assistant.connector.connection.application.port;

import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.util.Map;
import java.util.Optional;

/**
 * 칸이나 단추 연결이 있는 원격 플러그인의 원격 서버에 값과 함께 붙어 마지막 목록을 받는다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격
 * 중계」 의 마지막 목록). 위 하위 기능 {@code connector.secret} 이 구현한다. 트랜잭션 밖에서 부른다.
 */
public interface ConnectorRelayProbe {

    /**
     * 헤더 틀에 값을 넣어 {@code initialize} 와 {@code tools/list} 를 받는다.
     *
     * @param manifest 원격 주소와 헤더 틀, 도구 선언을 읽는다
     * @param accessToken 단추 연결이면 {@code Authorization: Bearer} 로 넣을 토큰. 직접 입력한 연결이면 null
     * @return {@code relay_tools} 칸에 쓸 JSON. 닿지 못했거나 거절됐거나 너무 크면 빈 값이다
     */
    Optional<String> snapshot(ConnectorManifest manifest, Map<String, String> values, String accessToken);
}
