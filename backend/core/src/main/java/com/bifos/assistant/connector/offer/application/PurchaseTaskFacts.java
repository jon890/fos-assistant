package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.action.application.ConnectorApprovalRows;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialSummaries;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.offer.application.dto.PluginCall;
import com.bifos.assistant.connector.offer.application.dto.PurchaseTask;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사 달라고 맡긴 플러그인 구매 일의 사실을 읽는다. 판정은 하지 않는다(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」).
 *
 * <p>일 하나는 판매처를 고른 상품 카드({@code CHOSEN})나, 어느 카드에서도 열리지 않은 위험도 {@code PURCHASE} 승인 줄이다. 새 주문서 준비가
 * 앞 줄을 대신해 닫은 줄({@code replaced})은 같은 일의 다시 준비라 일로 세지 않는다. 최종 승인 뒤 금액이 바뀌어 다시 승인하는 시도도
 * 원래 상품 카드의 구매 일에 속한다. 플러그인 이름을 모른다.
 *
 * <p>트랜잭션을 열지 않는다. 저장소 호출마다 자기 읽기 트랜잭션으로 돈다. 상품 주소를 열지 못한 예외가 감싼 트랜잭션을 롤백 전용으로
 * 만들지 않게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PurchaseTaskFacts {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProductOfferRepository offers;
    private final ConnectorActionRepository actions;
    private final ConnectorFinancialSummaries summaries;
    private final ConnectorCatalogCache catalog;


    /**
     * {@code from} 뒤에 시작한 일을 시작 시각 순으로 돌려준다. 카드는 만든 시각, 승인 줄은 만든 시각으로 찾는다.
     *
     * <p>새 주문서 준비가 앞 승인 줄을 대신해 닫으면({@code replaced}) 대신한 줄이 같은 일을 이어받는다. 카드로 시작한 일도 같다.
     *
     * @param readUrls 카드 없는 승인 줄의 상품 주소를 그 사용자의 key 로 열어 읽는가. 판정 대기 수만 셀 때는 읽지 않는다
     */
    public List<PurchaseTask> startedSince(Instant from, boolean readUrls) {
        List<ProductOffer> chosen = offers.findByStatusAndCreatedAtGreaterThanEqualOrderByIdAsc(OfferStatus.CHOSEN, from);
        List<ConnectorAction> purchases = actions.findByRiskAndStatusIsNotNullAndCreatedAtGreaterThanEqualOrderByIdAsc(ToolRisk.PURCHASE, from);
        Map<Long, ConnectorAction> byId = purchases.stream().collect(Collectors.toMap(ConnectorAction::id, Function.identity()));
        Set<Long> fromCards = new HashSet<>();
        if (!purchases.isEmpty()) {
            purchases.stream().filter(action -> action.productOfferId() != null).map(ConnectorAction::id).forEach(fromCards::add);
            offers.findByActionIdIn(byId.keySet()).forEach(offer -> fromCards.add(offer.actionId()));
        }
        List<PurchaseTask> tasks = new ArrayList<>();
        for (ProductOffer offer : chosen) {
            ConnectorAction action = offer.actionId() == null ? null
                : Optional.ofNullable(byId.get(offer.actionId())).orElseGet(() -> actions.findById(offer.actionId()).orElse(null));
            fromCards.add(offer.actionId());
            action = lastOf(action, purchases, fromCards);
            tasks.add(ofCard(offer, action));
        }
        for (ConnectorAction action : purchases) {
            if (fromCards.contains(action.id())) {
                continue;
            }
            // 카드 없이 시작한 일도 대신한 줄이 이어받는다. 시작 실행과 시각은 처음 줄, 결과는 마지막 줄이다.
            ConnectorAction last = lastOf(action, purchases, fromCards);
            if (!ConnectorApprovalRows.REPLACED.equals(last.errorCode())) {
                tasks.add(of(last, false, action.originExecutionId(), action.createdAt(), readUrls ? urlOf(last) : null));
            }
        }
        tasks.sort(Comparator.comparing(PurchaseTask::startedAt).thenComparing(PurchaseTask::originExecutionId));
        return List.copyOf(tasks);
    }


    /**
     * 대신 닫힌 승인 줄이면 그 뒤에 같은 대화, 사용자, 플러그인에서 카드 없이 만든 첫 승인 줄로 따라간다. 따라간 줄은 {@code taken} 에 넣어
     * 따로 일로 세지 않는다.
     */
    private static ConnectorAction lastOf(ConnectorAction action, List<ConnectorAction> purchases, Set<Long> taken) {
        ConnectorAction current = action;
        while (current != null && ConnectorApprovalRows.REPLACED.equals(current.errorCode())) {
            ConnectorAction replaced = current;
            ConnectorAction next = purchases.stream()
                .filter(other -> other.id() > replaced.id() && !taken.contains(other.id())
                    && Objects.equals(other.conversationId(), replaced.conversationId()) && Objects.equals(other.userId(), replaced.userId())
                    && Objects.equals(other.connectorId(), replaced.connectorId()))
                .findFirst().orElse(null);
            if (next == null) {
                break;
            }
            taken.add(next.id());
            current = next;
        }
        return current;
    }


    /**
     * 비서가 화면 조작으로 주문서를 사람에게 넘겼으면 그 넘기기를 담은 일이다. 이 카드는 일의 승인 줄이 아닌 따로 만든 줄에 있어 {@link #startedSince} 가 읽지 못한다. 여러 번
     * 넘겼으면 마지막 카드를 본다. 넘긴 주문서가 없으면 받은 일 그대로다.
     *
     * @param executionIds 그 일에 든 실행
     */
    public PurchaseTask withHandedSheet(PurchaseTask task, Collection<Long> executionIds) {
        List<ConnectorAction> sheets = actions.findHandedSheets(executionIds, task.originExecutionId(), task.startedAt());
        return sheets.isEmpty() ? task : task.handedSheet(sheets.getLast().handoff());
    }


    /** 그 대화에서 그 플러그인 도구를 판정한 줄이다. 허용과 거절이 모두 든다. */
    public List<PluginCall> callsIn(Long conversationId, String connectorId) {
        return actions.findByConversationIdAndConnectorIdOrderByIdAsc(conversationId, connectorId).stream()
            .map(action -> new PluginCall(action.originExecutionId(), action.hermesTool(), action.createdAt()))
            .toList();
    }


    /** 플러그인 선언의 제목이다. 카탈로그를 읽지 못하면 빈 값이다. */
    public Optional<String> titleOf(String connectorId) {
        try {
            return catalog.find(connectorId).map(ConnectorManifest::title);
        } catch (RuntimeException ex) {
            log.warn("플러그인 제목을 읽지 못했다 connector={} kind={}", connectorId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private PurchaseTask ofCard(ProductOffer offer, ConnectorAction action) {
        JsonNode choice = readChoice(offer.choice());
        Instant chosenAt = instant(choice, "chosen_at").orElse(offer.createdAt());
        String url = choice != null && choice.path("url").isString() ? choice.path("url").stringValue() : null;
        if (action == null) {
            return new PurchaseTask(null, true, offer.userId(), offer.conversationId(), offer.originExecutionId(), offer.connectorId(),
                chosenAt, url, null, null, null, false, null, null, null);
        }
        return of(action, true, offer.originExecutionId(), chosenAt, url);
    }


    private static PurchaseTask of(ConnectorAction action, boolean card, Long originExecutionId, Instant startedAt, String url) {
        var handoff = action.handoff();
        Instant closedAt = handoff == null ? null : handoff.closedAt();
        Instant resumedAt = action.waiting() == null ? null : action.waiting().resumedAt();
        Instant settled = Stream.of(action.decidedAt(), action.executedAt(), resumedAt, closedAt)
            .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        return new PurchaseTask(action.id(), card, action.userId(), action.conversationId(), originExecutionId, action.connectorId(),
            startedAt, url, status(action), action.errorCode(),
            handoff == null ? null : handoff.need(),
            handoff != null && handoff.note() != null, closedAt,
            handoff == null ? null : handoff.outcome(), settled);
    }


    private static PurchaseTaskStatus status(ConnectorAction action) {
        if (action.status() == null) {
            return null;
        }
        if ("{\"status\":\"PURCHASE_CONFIRMED\"}".equals(action.resultText())) {
            return PurchaseTaskStatus.PURCHASE_CONFIRMED;
        }
        return PurchaseTaskStatus.of(action.status());
    }


    private String urlOf(ConnectorAction action) {
        try {
            return summaries.checkoutUrlOf(action).orElse(null);
        } catch (RuntimeException ex) {
            log.warn("구매 일의 상품 주소를 열지 못했다 actionId={} kind={}", action.id(), ex.getClass().getSimpleName());
            return null;
        }
    }


    private static JsonNode readChoice(String choice) {
        if (choice == null) {
            return null;
        }
        try {
            return JSON.readTree(choice);
        } catch (RuntimeException ex) {
            return null;
        }
    }


    private static Optional<Instant> instant(JsonNode node, String field) {
        if (node == null || !node.path(field).isString()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(node.path(field).stringValue()));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
