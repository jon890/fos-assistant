package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorIconView;
import com.bifos.assistant.hermes.application.dto.ConnectorAppearance;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 결과 메시지가 출처 아이콘을 그릴 플러그인 id, 이름, 아이콘 목록이다(check-result-message 설계 「화면」).
 *
 * <p>연결 화면의 목록은 요청마다 Hermes 에서 manifest 를 읽고 연결과 바인딩까지 넣어 무겁다. 이 조회는 카탈로그 캐시만 읽는다. 아이콘은
 * 보관 시간만큼 늦어도 위험이 없다. 카탈로그를 읽지 못하면 빈 목록이고 화면은 기본 아이콘을 그린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorIcons {

    private final ConnectorCatalogCache catalog;


    public List<ConnectorIconView> all() {
        try {
            return catalog.manifests().stream()
                .map(manifest -> new ConnectorIconView(
                    manifest.id(),
                    manifest.title(),
                    (manifest.appearance() == null ? ConnectorAppearance.NONE : manifest.appearance()).icon()))
                .toList();
        } catch (RuntimeException ex) {
            log.warn("플러그인 아이콘 목록을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return List.of();
        }
    }
}
