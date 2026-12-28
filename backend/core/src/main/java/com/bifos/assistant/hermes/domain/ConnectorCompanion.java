package com.bifos.assistant.hermes.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 플러그인이 함께 연결하면 좋다고 적은 다른 플러그인 하나다. 칸과 상한은 {@code connectors/README.md} 의 「assistant.json」 이 갖고, 대시보드
 * plugin 이 검사한 뒤 카탈로그에 낸다. Control Plane 은 같은 사용자의 준비된 연결을 독립 기능의 담당 에이전트에도 붙일 때 이 선언을 읽는다.
 *
 * @param id 함께 연결하면 좋은 플러그인의 번호
 * @param reason 연결 화면에 그대로 보이는 한 문장
 */
public record ConnectorCompanion(String id, String reason) {

    /** 항목 수와 {@code reason} 글자 수의 상한이다. 대시보드 plugin 의 검사와 같다. */
    public static final int MAX = 5;
    public static final int REASON_MAX = 80;


    /** 카탈로그에서 읽은 목록이 규칙에 맞으면 그대로, 하나라도 어긋나면 빈 목록이다. 대시보드 plugin 처럼 칸 전체를 버린다. */
    public static List<ConnectorCompanion> accepted(String connectorId, List<ConnectorCompanion> declared) {
        if (declared.size() > MAX) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        seen.add(connectorId);
        for (ConnectorCompanion companion : declared) {
            if (companion.id() == null || !seen.add(companion.id()) || companion.reason() == null
                || companion.reason().codePointCount(0, companion.reason().length()) > REASON_MAX) {
                return List.of();
            }
        }
        return List.copyOf(declared);
    }
}
