package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.financial.application.dto.PurchasePaymentEvidence;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.CardChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.PointChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.PointsMode;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.Status;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** 사용자 데이터 key 로만 읽는 주문서 준비와 카드 개정이다. */
public record CheckoutDraft(long executionId, long rootId, long connectionId, String bindingUpdatedAt, String connectionUpdatedAt,
    String startedAt, String productTab, String productDocument, List<String> checkoutPages, List<String> avoidLabels,
    long revision, Sheet sheet, boolean ended, Long handoffId) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public Instant expiry() {
        return Instant.parse(startedAt).plusSeconds(1800);
    }


    public CheckoutDraft navigated(String tab, String document) {
        if (!PurchasePaymentEvidence.token(tab, 128) || !PurchasePaymentEvidence.token(document, 128)) {
            throw new IllegalArgumentException("invalid product tab");
        }
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, tab, document, checkoutPages, avoidLabels, revision, sheet, ended, null);
    }


    public CheckoutDraft ready(Sheet observed) {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision + 1, observed, false, null);
    }


    public CheckoutDraft end() {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, true, null);
    }


    /** 막힌 준비를 처음부터 다시 한다. 시작 시각과 개정은 그대로라 같은 준비 권한(같은 30분)을 쓴다. */
    public CheckoutDraft restart() {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, null, null, checkoutPages,
            avoidLabels, revision, null, false, null);
    }


    public CheckoutDraft handoff(Long id) {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, ended, id);
    }


    public String write() {
        return JSON.writeValueAsString(this);
    }


    public static CheckoutDraft read(String raw) {
        return JSON.readValue(raw, CheckoutDraft.class);
    }


    public PurchaseApprovalView view(UUID offerId, Instant now, boolean executing) {
        Status status = ended ? (executing ? Status.EXECUTING : Status.FINISHED) : now.isBefore(expiry()) ? Status.READY : Status.EXPIRED;
        return new PurchaseApprovalView(offerId, revision, expiry(), sheet.title(), sheet.options(), sheet.quantity(), sheet.orderTotalKrw(),
            sheet.usablePointsKrw(), List.of(sheet.points(PointsMode.ALL), sheet.points(PointsMode.NONE)),
            sheet.cards().stream().map(card -> new CardChoice(card.id(), card.label())).toList(), sheet.defaultCardId(),
            sheet.defaultPointsMode(), status);
    }


    public record Sheet(String tab, String document, String checkoutRef, String button, String product, String title, List<String> options, int quantity,
        long orderTotalKrw, long usablePointsKrw, boolean allAvailable, boolean noneAvailable, List<Card> cards,
        UUID defaultCardId, PointsMode defaultPointsMode) {
        public Sheet {
            if (!PurchasePaymentEvidence.text(title, 200) || !PurchasePaymentEvidence.amount(usablePointsKrw)
                || !PurchasePaymentEvidence.amount(orderTotalKrw) || cards == null || cards.size() > 20
                || defaultPointsMode == null) {
                throw new IllegalArgumentException("invalid purchase sheet");
            }
            var ids = new HashSet<UUID>();
            var refs = new HashSet<String>();
            var labels = new HashSet<String>();
            for (Card card : cards) {
                if (!ids.add(card.id()) || !refs.add(card.ref()) || !labels.add(card.label())) {
                    throw new IllegalArgumentException("ambiguous purchase card");
                }
            }
            if (defaultCardId != null && !ids.contains(defaultCardId)) {
                throw new IllegalArgumentException("default card missing");
            }
            // 금액을 임의로 섞어 읽지 않는다. 증거 생성과 같은 주문·문서 모양을 여기서 확인한다.
            new PurchasePaymentEvidence(tab, document, checkoutRef, button, product, options, quantity, "KRW", orderTotalKrw, orderTotalKrw, 0, null);
            options = List.copyOf(options);
            cards = List.copyOf(cards);
        }


        public Sheet defaults(PointsMode mode, UUID card) {
            if (!points(mode).enabled() || card != null && cards.stream().noneMatch(choice -> choice.id().equals(card))) {
                throw new IllegalArgumentException("purchase choice unavailable");
            }
            return new Sheet(tab, document, checkoutRef, button, product, title, options, quantity, orderTotalKrw, usablePointsKrw,
                allAvailable, noneAvailable, cards, card, mode);
        }


        public PointChoice points(PointsMode mode) {
            long points = mode == PointsMode.ALL ? Math.min(orderTotalKrw, usablePointsKrw) : 0;
            long charge = orderTotalKrw - points;
            boolean available = mode == PointsMode.ALL ? allAvailable : noneAvailable;
            return new PointChoice(mode, points, charge, available && (charge == 0 || !cards.isEmpty()));
        }


        public PurchasePaymentEvidence approve(PointsMode mode, UUID cardId) {
            if (mode == null) {
                throw new IllegalArgumentException("points mode required");
            }
            PointChoice choice = points(mode);
            if (!choice.enabled() || (choice.chargeKrw() == 0 && cardId != null)) {
                throw new IllegalArgumentException("purchase choice unavailable");
            }
            String ref = choice.chargeKrw() == 0 ? null : cards.stream().filter(card -> card.id().equals(cardId))
                .findFirst().map(Card::ref).orElseThrow(() -> new IllegalArgumentException("card choice unavailable"));
            return new PurchasePaymentEvidence(tab, document, checkoutRef, button, product, options, quantity, "KRW", orderTotalKrw,
                choice.pointsKrw(), choice.chargeKrw(), ref);
        }
    }

    public record Card(UUID id, String ref, String label) {
        public Card {
            if (id == null || !PurchasePaymentEvidence.text(ref, 160) || !PurchasePaymentEvidence.text(label, 80)
                || label.equals(ref) || label.codePoints().filter(Character::isDigit).count() > 4) {
                throw new IllegalArgumentException("invalid purchase card");
            }
        }
    }
}
