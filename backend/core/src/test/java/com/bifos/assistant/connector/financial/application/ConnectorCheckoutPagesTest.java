package com.bifos.assistant.connector.financial.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ConnectorCheckoutPagesTest {
    @Test
    @DisplayName("판매처가 선언한 주문서 주소는 맡는 호스트 목록과 별도로 모은다")
    void listsDeclaredCheckoutPages() {
        ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
        ConnectorManifest shop = mock(ConnectorManifest.class);
        when(shop.executionGuard()).thenReturn(JsonMapper.builder().build().readTree("""
            {"navigation":{"checkout_pages":["https://shop.example.com/cart/step2"],"avoid_labels":[]}}"""));
        when(catalog.manifests()).thenReturn(List.of(mock(ConnectorManifest.class), shop));
        assertThat(new ConnectorCheckoutPages(catalog).checkoutPages()).containsExactly("https://shop.example.com/cart/step2");
    }
}
