package com.bifos.assistant.hermes.application.dto;

import java.util.List;

/**
 * 플러그인의 버전과 최근 바뀐 점, 전체 기록 주소다. 검증을 통과한 칸만 담고 없거나 틀린 칸은 null 이다
 * (docs/features/connectors/plugin-version/design.md).
 *
 * @param version {@code 0.2.0} 같은 숫자 세 자리
 * @param changes 새것부터 최근 1~3개 버전의 바뀐 점. 버전이 없으면 null
 * @param changelogUrl 전체 변경 기록의 {@code https://} 주소
 */
public record ConnectorRelease(String version, List<ConnectorChange> changes, String changelogUrl) {


    public static final ConnectorRelease NONE = new ConnectorRelease(null, null, null);

    public ConnectorRelease {
        changes = changes == null ? null : List.copyOf(changes);
    }
}
