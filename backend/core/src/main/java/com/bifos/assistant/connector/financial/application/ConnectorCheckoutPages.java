package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.browser.application.port.BrowserCheckoutPages;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 구매 탭 허락과 같은 판매처 선언으로 일반 브라우저 조작을 막을 주문서 주소를 모은다. */
@Component
@RequiredArgsConstructor
class ConnectorCheckoutPages implements BrowserCheckoutPages {
    private final ConnectorCatalogCache catalog;


    @Override
    public List<String> checkoutPages() {
        return catalog.manifests().stream()
            .map(ConnectorPurchaseNavigation::read)
            .flatMap(Optional::stream)
            .flatMap(navigation -> navigation.checkoutPages().stream())
            .toList();
    }
}
