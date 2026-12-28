package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 구매 탭 허락을 승인 줄에서 읽는다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). 저장하지 않고 판정마다 그
 * 대화의 가장 최근 기다림 줄을 읽는다. 승인한 상품, 옵션, 수량은 봉인한 실행 원문에서, 주문서 주소와 피할 단추 이름은 플러그인 선언에서 온다.
 * 읽지 못하면 허락이 없고 지금처럼 승인 카드를 띄운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ConnectorPurchaseTabGrants implements PurchaseTabGrants {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final TextCipher cipher;
    private final FinancialDigest digest;
    private final ConnectorManifests connectorManifests;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final UserBrowserRepository browsers;
    private final CardBrowserKeys keys;


    @Override
    public Optional<Grant> find(BrowserKey browserKey, BrowserTabScope scope, String tabId) {
        if (scope.conversationId() == null || tabId == null) {
            return Optional.empty();
        }
        try {
            var read = new TransactionTemplate(transactionManager);
            read.setReadOnly(true);
            Optional<Approved> approved = read.execute(status -> browsers.find(browserKey).flatMap(current -> actions
                .findLatestInScope(browserKey.userId(), scope.conversationId(), ActionStatus.WAITING, scope.subtaskId()).stream().findFirst()
                .filter(action -> granted(action, tabId))
                .filter(action -> sameScreen(action, current))
                .flatMap(this::approved)));
            if (approved == null || approved.isEmpty()) {
                return Optional.empty();
            }
            var manifest = connectorManifests.find(approved.get().connectorId());
            return manifest.flatMap(ConnectorPurchaseNavigation::read)
                .map(navigation -> new Grant(approved.get().url(), approved.get().labels(), approved.get().quantity(),
                    navigation.checkoutPages(), navigation.avoidLabels()));
        } catch (RuntimeException ex) {
            log.warn("구매 탭 허락을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private boolean sameScreen(ConnectorAction action, UserBrowser current) {
        return current.screenSince() != null && action.waiting().since() != null
            && !current.screenSince().isAfter(action.waiting().since())
            && keys.ofExecution(action.userId(), action.originExecutionId()).flatMap(browsers::find)
                .filter(browser -> browser.id().equals(current.id())).isPresent();
    }


    /** 비서를 기다리는 줄이 그 탭을 넘겼고 수명 안이며, 사람에게 넘긴 카드가 열려 있지 않은가. */
    private boolean granted(ConnectorAction action, String tabId) {
        return action.risk() == ToolRisk.PURCHASE && action.waiting() != null && ActionWaiting.AGENT.equals(action.waiting().step())
            && action.expiresAt() != null && action.expiresAt().isAfter(clock.instant())
            && action.handoff() != null && Objects.equals(action.handoff().tab(), tabId)
            && (action.handoff().need() == null
                || action.handoff().need() == HandoffNeed.UNEXPECTED_PAGE && action.handoff().closedAt() != null);
    }


    private Optional<Approved> approved(ConnectorAction action) {
        return contents.findById(action.id()).map(row -> {
            JsonNode args = JSON.readTree(ConnectorExecutionSnapshot.open(action, row, cipher, digest).executionArgsJson());
            List<String> labels = new ArrayList<>();
            args.path("optionLabels").forEach(label -> labels.add(label.stringValue()));
            return new Approved(action.connectorId(), args.path("url").stringValue(), labels, args.path("quantity").intValue());
        });
    }


    private record Approved(String connectorId, String url, List<String> labels, int quantity) {
    }
}
