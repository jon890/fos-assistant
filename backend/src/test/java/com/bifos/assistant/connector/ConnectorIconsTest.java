package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorIcons;
import com.bifos.assistant.connector.connection.application.dto.ConnectorIconView;
import com.bifos.assistant.hermes.application.dto.ConnectorAppearance;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과 메시지의 출처 아이콘을 그릴 플러그인 목록이 카탈로그 캐시에서 오는지 본다(check-result-message 설계 「화면」). */
class ConnectorIconsTest {
    private static final String ICON = "data:image/svg+xml;base64,PHN2Zy8+";

    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorIcons icons = new ConnectorIcons(catalog);


    @Test
    @DisplayName("플러그인마다 id, 이름, 선언한 아이콘을 주고 아이콘이 없으면 null 이다")
    void listsIdTitleAndIcon() {
        when(catalog.manifests()).thenReturn(List.of(
            manifest("gmail", "Gmail", new ConnectorAppearance(ICON, null)),
            new ConnectorManifest("naver-shopping", "네이버 쇼핑", "", List.of(), null, "naver-shopping", 2, List.of())));

        assertThat(icons.all()).containsExactly(
            new ConnectorIconView("gmail", "Gmail", ICON),
            new ConnectorIconView("naver-shopping", "네이버 쇼핑", null));
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 빈 목록이고 실패하지 않는다")
    void catalogFailureGivesEmptyList() {
        when(catalog.manifests()).thenThrow(new IllegalStateException("dashboard down"));

        assertThat(icons.all()).isEmpty();
    }


    private static ConnectorManifest manifest(String id, String title, ConnectorAppearance appearance) {
        return new ConnectorManifest(id, title, "", List.of(), null, id, 2, List.of(), List.of(), appearance, false, false,
            null, null, null, null, null, null, null, null, List.of(), List.of());
    }
}
