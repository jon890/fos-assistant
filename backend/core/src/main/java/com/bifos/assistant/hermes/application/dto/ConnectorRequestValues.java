package com.bifos.assistant.hermes.application.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Control Plane 이 실행 밖 호출의 요청 본문에 넣는 그 연결의 값이다(docs/features/platform/user-secret-store/design.md 의
 * 「Control Plane 이 부르는 경로」). 대시보드는 이 값이 있으면 Hermes 쪽 파일을 읽지 않는다.
 *
 * @param values 칸 key 를 키로 한 값
 * @param oauthTokenUrl 단추 연결이면 토큰 통로 주소, 아니면 null
 * @param revision 값을 풀기 전에 읽은 연결의 {@code updatedAt}. 본문에는 넣지 않는다. 부른 쪽이 사용을 따로 알리면 null
 */
public record ConnectorRequestValues(Map<String, String> values, String oauthTokenUrl, Instant revision) {

    public ConnectorRequestValues {
        values = Map.copyOf(values);
    }


    /** 값과 통로 주소를 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "ConnectorRequestValues[hidden]";
    }
}
