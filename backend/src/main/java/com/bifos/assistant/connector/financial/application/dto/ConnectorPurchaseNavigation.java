package com.bifos.assistant.connector.financial.application.dto;

import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 주문서 준비 선언의 {@code execution_guard.navigation} 이다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). 구매 탭 허락이
 * 쓴다. 대시보드 plugin 의 {@code _guard_navigation} 과 같은 모양을 본다. 서비스 이름을 모른다.
 *
 * @param checkoutPages 허락을 두지 않을 주문서 주소의 {@code https://} 앞부분
 * @param avoidLabels 허락 안에서도 누르지 않을 단추 이름 낱말
 */
public record ConnectorPurchaseNavigation(List<String> checkoutPages, List<String> avoidLabels) {
    private static final String PAGE = "https://[a-z0-9.-]{1,253}(?::[0-9]{1,5})?/[A-Za-z0-9._~/-]{0,200}";


    public ConnectorPurchaseNavigation {
        checkoutPages = List.copyOf(checkoutPages);
        avoidLabels = List.copyOf(avoidLabels);
    }


    /** 선언이 없으면 빈 값이다. 모양이 틀리면 {@link IllegalArgumentException} 이다. */
    public static Optional<ConnectorPurchaseNavigation> read(ConnectorManifest manifest) {
        JsonNode guard = manifest.executionGuard();
        JsonNode node = guard == null ? null : guard.get("navigation");
        if (node == null) {
            return Optional.empty();
        }
        require(node.isObject() && node.propertyNames().equals(Set.of("checkout_pages", "avoid_labels")));
        List<String> pages = strings(node.get("checkout_pages"), 1, 8);
        require(pages.stream().allMatch(page -> page.matches(PAGE)));
        List<String> labels = strings(node.get("avoid_labels"), 0, 16);
        require(labels.stream().allMatch(label -> !label.isBlank() && label.strip().equals(label) && label.length() <= 40));
        return Optional.of(new ConnectorPurchaseNavigation(pages, labels));
    }


    /** 그 주소가 주문서 주소인가. 앞부분이 같으면 주문서다. */
    public boolean checkout(String url) {
        return url != null && checkoutPages.stream().anyMatch(url::startsWith);
    }


    private static List<String> strings(JsonNode node, int min, int max) {
        require(node != null && node.isArray() && node.size() >= min && node.size() <= max);
        var values = new ArrayList<String>();
        var seen = new HashSet<String>();
        for (JsonNode each : node) {
            require(each.isString() && seen.add(each.stringValue()));
            values.add(each.stringValue());
        }
        return values;
    }


    private static void require(boolean condition) {
        if (!condition) {
            throw new IllegalArgumentException("purchase navigation unavailable");
        }
    }
}
