package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.browser.application.port.BrowserCheckoutPages;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 구매 탭 허락과 같은 판매처 선언으로 일반 브라우저 조작을 막을 주문서 주소를 모은다. */
@Slf4j
@Component
@RequiredArgsConstructor
class ConnectorCheckoutPages implements BrowserCheckoutPages {
    private final ConnectorCatalogCache catalog;


    @Override
    public Predicate<String> blocked() {
        var valid = new ArrayList<ConnectorPurchaseNavigation>();
        var invalidHosts = new HashSet<String>();
        for (ConnectorManifest manifest : catalog.manifests()) {
            try {
                ConnectorPurchaseNavigation.read(manifest).ifPresent(valid::add);
            } catch (IllegalArgumentException ex) {
                log.warn("판매처의 주문서 주소 선언을 읽지 못했다 connector={}", manifest.id());
                Set<String> hosts = declaredHosts(manifest);
                if (hosts.isEmpty()) {
                    // 어느 판매처의 요청인지 가릴 수 없으므로 다른 판매처의 호스트가 있어도 모두 멈춘다.
                    return url -> true;
                }
                invalidHosts.addAll(hosts);
            }
        }
        return url -> valid.stream().anyMatch(navigation -> navigation.checkout(url))
            || invalidHosts.stream().anyMatch(host -> LoginSites.belongs(WebHosts.host(url), host));
    }


    /** 경로를 신뢰할 수 없으면 그 판매처가 맡는 호스트와 선언에서 식별할 수 있는 주문서 호스트를 통째로 막는다. */
    private static Set<String> declaredHosts(ConnectorManifest manifest) {
        var hosts = new HashSet<>(manifest.ownedSites());
        var pages = manifest.executionGuard().path("navigation").path("checkout_pages");
        if (pages.isString()) {
            hosts.add(WebHosts.host(pages.stringValue()));
        } else {
            for (var page : pages) {
                if (page.isString()) {
                    hosts.add(WebHosts.host(page.stringValue()));
                }
            }
        }
        hosts.removeIf(String::isBlank);
        return hosts;
    }
}
