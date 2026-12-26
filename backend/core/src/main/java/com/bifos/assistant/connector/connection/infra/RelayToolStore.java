package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.connector.connection.domain.RelayTools;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 원격 서버에서 받은 도구 목록을 연결의 마지막 목록({@code relay_tools})에 쓰는 하나뿐인 길이다. 등록과 연결 확인, 중계가 함께 쓴다
 * (docs/features/connectors/google-drive/design.md 의 「도구 목록 거르기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RelayToolStore {
    private final ConnectorConnectionRepository connections;


    /**
     * 원격 서버에 묻기 전의 목록이 그대로면 받은 목록을 쓴다. 그 사이 다른 요청이 썼으면 어느 쪽이 새것인지 알 수 없어, 두 목록 모두에서 열린
     * 도구만 남겨 쓴다. 뺀 도구는 겹치지 않은 다음 목록이 되살린다.
     *
     * <p>주인 행을 잠근 트랜잭션 안에서 부른다. 이 칸을 쓰는 길이 모두 그 잠금을 먼저 잡아, 읽고 비교하고 쓰는 사이 다른 요청이 끼지 않는다.
     * MySQL 의 기본 비교는 대소문자를 가리지 않아 조건부 update 대신 여기서 비교한다. 잠그기 전에 그 트랜잭션에서 다른 것을 읽으면 옛 목록이
     * 보일 수 있다.
     *
     * @param before 원격 서버에 묻기 전에 읽은 글. 목록이 없었으면 null
     * @param received 받은 목록으로 만든 글. 중계하지 않는 플러그인이면 null 이고 칸을 비운다
     * @return 칸에 남은 글
     */
    public String save(long connectionId, ConnectorManifest manifest, String before, String received) {
        String current = connections.findRelayTools(connectionId).orElse(null);
        String next = received;
        if (received != null && !Objects.equals(current, before)) {
            log.info("connector {} relay tools merged: changed_meanwhile", manifest.id());
            next = RelayTools.agreed(manifest, current, received);
        }
        if (!Objects.equals(next, current)) {
            connections.writeRelayTools(connectionId, next);
        }
        return next;
    }
}
