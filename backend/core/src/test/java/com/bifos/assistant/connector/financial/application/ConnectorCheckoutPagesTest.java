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
        var blocked = new ConnectorCheckoutPages(catalog).blocked();
        assertThat(blocked.test("https://shop.example.com/cart/step2?id=1")).isTrue();
        assertThat(blocked.test("https://shop.example.com/cart/step1")).isFalse();
    }


    @Test
    @DisplayName("잘못된 선언의 판매처를 식별하지 못하면 앞서 다른 판매처를 식별했어도 모든 조작을 막는다")
    void unidentifiedInvalidNavigationStopsAllActions() {
        ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
        var json = JsonMapper.builder().build();
        ConnectorManifest known = mock(ConnectorManifest.class);
        when(known.ownedSites()).thenReturn(List.of("known.example.com"));
        when(known.executionGuard()).thenReturn(json.readTree("""
            {"navigation":{"checkout_pages":[],"avoid_labels":[]}}"""));
        ConnectorManifest unknown = mock(ConnectorManifest.class);
        when(unknown.ownedSites()).thenReturn(List.of());
        when(unknown.executionGuard()).thenReturn(json.readTree("""
            {"navigation":{"checkout_pages":["shop.example.org/cart/step2"],"avoid_labels":[]}}"""));
        when(catalog.manifests()).thenReturn(List.of(known, unknown));

        var blocked = new ConnectorCheckoutPages(catalog).blocked();
        assertThat(blocked.test("https://shop.example.org/cart/step2")).isTrue();
        assertThat(blocked.test("https://other.example.org/posts")).isTrue();
    }


    @Test
    @DisplayName("한 판매처의 주문서 선언이 잘못되면 그 판매처의 호스트만 막고 다른 판매처의 주문서 규칙은 지킨다")
    void isolatesInvalidNavigation() {
        ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
        var json = JsonMapper.builder().build();
        ConnectorManifest invalid = mock(ConnectorManifest.class);
        when(invalid.ownedSites()).thenReturn(List.of("broken.example.org"));
        when(invalid.executionGuard()).thenReturn(json.readTree("""
            {"navigation":{"checkout_pages":["https://sheet.example.com/cart/step2", 42],"avoid_labels":[]}}"""));
        ConnectorManifest valid = mock(ConnectorManifest.class);
        when(valid.executionGuard()).thenReturn(json.readTree("""
            {"navigation":{"checkout_pages":["https://shop.example.com/cart/step2"],"avoid_labels":[]}}"""));
        when(catalog.manifests()).thenReturn(List.of(invalid, valid));
        var blocked = new ConnectorCheckoutPages(catalog).blocked();
        assertThat(blocked.test("https://m.broken.example.org/product")).isTrue();
        assertThat(blocked.test("https://sheet.example.com/cart/step1")).isTrue();
        assertThat(blocked.test("https://shop.example.com/cart/step2")).isTrue();
        assertThat(blocked.test("https://shop.example.com/order/list")).isFalse();
        assertThat(blocked.test("https://other.example.org/posts")).isFalse();
        assertThat(blocked.test("https://sheet.example.com.example.org/")).isFalse();
    }
}
