package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalStatus;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalView;
import com.bifos.assistant.shared.contract.common.PurchaseCardChoice;
import com.bifos.assistant.shared.contract.common.PurchaseChoiceGroup;
import com.bifos.assistant.shared.contract.common.PurchaseChoiceOption;
import com.bifos.assistant.shared.contract.common.PurchaseFact;
import com.bifos.assistant.shared.contract.common.PurchasePointChoice;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** 사용자 데이터 key 로만 읽는 주문서 준비와 카드 개정이다. */
public record CheckoutDraft(long executionId, long rootId, long connectionId, String bindingUpdatedAt, String connectionUpdatedAt,
    String startedAt, String productTab, String productDocument, List<String> checkoutPages, List<String> avoidLabels,
    long revision, Sheet sheet, boolean ended, Long handoffId, Instant observedAt, Long paymentRootId) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 결제 묶음 칸이 생기기 전 모양이다. 묶음 번호는 비어 있다. */
    public CheckoutDraft(long executionId, long rootId, long connectionId, String bindingUpdatedAt, String connectionUpdatedAt,
        String startedAt, String productTab, String productDocument, List<String> checkoutPages, List<String> avoidLabels,
        long revision, Sheet sheet, boolean ended, Long handoffId, Instant observedAt) {
        this(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument, checkoutPages,
            avoidLabels, revision, sheet, ended, handoffId, observedAt, null);
    }


    /**
     * 새 승인 카드를 결제 묶음에 붙인다. 승인 API 가 승인 줄을 만들 때 이 번호의 묶음이 아직 새 승인을 기다리면 그 묶음에 넣는다
     * (docs/features/connectors/payment-handoff/design.md 의 「새 승인 카드를 묶음에 붙이는 길(REQ2, REQ8)」).
     */
    public CheckoutDraft forPayment(Long rootId) {
        return new CheckoutDraft(executionId, this.rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, ended, handoffId, observedAt, rootId);
    }


    public Instant screenObservedAt() {
        return observedAt == null ? Instant.parse(startedAt) : observedAt;
    }


    public Instant expiry() {
        return Instant.parse(startedAt).plusSeconds(1800);
    }


    public CheckoutDraft navigated(String tab, String document, Instant readAt) {
        if (!PurchasePaymentEvidence.token(tab, 128) || !PurchasePaymentEvidence.token(document, 128)) {
            throw new IllegalArgumentException("invalid product tab");
        }
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, tab, document, checkoutPages, avoidLabels, revision, sheet, ended, null, readAt, paymentRootId);
    }


    public CheckoutDraft ready(Sheet observed, Instant readAt) {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision + 1, observed, false, null, readAt, paymentRootId);
    }


    public CheckoutDraft end() {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, true, null, observedAt, paymentRootId);
    }


    /** 다시 찾기로 끝낸다. 열린 준비 넘기기를 사건 수신기가 닫을 수 있게 그 번호를 남긴다. */
    public CheckoutDraft endForRetry() {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, true, handoffId, observedAt, paymentRootId);
    }


    /** 막힌 준비를 처음부터 다시 한다. 시작 시각과 개정은 그대로라 같은 준비 권한(같은 30분)을 쓴다. */
    public CheckoutDraft restart() {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, null, null, checkoutPages,
            avoidLabels, revision, null, false, null, null, paymentRootId);
    }


    /**
     * 넘기기가 끝난 뒤 이어 가는 실행의 준비로 옮긴다. 상품 탭 조작과 결제 승인은 이 실행 번호로 허락하므로, 앞 실행 번호를 두면 이어 가는 실행이 거절된다. 시작
     * 시각은 그대로라 준비 권한(30분)이 늘지 않는다.
     */
    public CheckoutDraft movedTo(long executionId, long rootId) {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, ended, handoffId, observedAt, paymentRootId);
    }


    public CheckoutDraft handoff(Long id) {
        return new CheckoutDraft(executionId, rootId, connectionId, bindingUpdatedAt, connectionUpdatedAt, startedAt, productTab, productDocument,
            checkoutPages, avoidLabels, revision, sheet, ended, id, observedAt, paymentRootId);
    }


    public String write() {
        return JSON.writeValueAsString(this);
    }


    public static CheckoutDraft read(String raw) {
        return JSON.readValue(raw, CheckoutDraft.class);
    }


    public PurchaseApprovalView view(UUID offerId, Instant now, boolean executing, boolean waiting) {
        PurchaseApprovalStatus status = ended ? (executing ? PurchaseApprovalStatus.EXECUTING : PurchaseApprovalStatus.FINISHED) : !now.isBefore(expiry()) ? PurchaseApprovalStatus.EXPIRED
            : waiting ? PurchaseApprovalStatus.WAITING : PurchaseApprovalStatus.READY;
        List<PurchasePointChoice> points = List.of(sheet.points(PurchasePointsMode.ALL), sheet.points(PurchasePointsMode.NONE));
        return new PurchaseApprovalView(offerId, revision, expiry(), sheet.title(), sheet.options(), sheet.quantity(), sheet.orderTotalKrw(),
            sheet.usablePointsKrw(), points, sheet.cards().stream().map(card -> new PurchaseCardChoice(card.id(), card.label())).toList(),
            sheet.defaultCardId(), sheet.defaultPointsMode(), status,
            sheet.shipping() == null ? List.of() : List.of(new PurchaseFact("shipping", sheet.shipping())), choices(points));
    }


    /** 승인 카드의 고를 묶음이다. 포인트 묶음은 늘 있고, 결제 수단 묶음은 등록 카드가 있을 때만 있다. */
    private List<PurchaseChoiceGroup> choices(List<PurchasePointChoice> points) {
        var pointGroup = new PurchaseChoiceGroup("points", sheet.defaultPointsMode().name(), points.stream()
            .map(point -> new PurchaseChoiceOption(point.mode().name(), point.mode() == PurchasePointsMode.ALL ? "모두 쓰기" : "쓰지 않기", point.pointsKrw(),
                point.chargeKrw(), point.enabled()))
            .toList());
        if (sheet.cards().isEmpty()) {
            return List.of(pointGroup);
        }
        return List.of(pointGroup, new PurchaseChoiceGroup("payment_method",
            sheet.defaultCardId() == null ? null : sheet.defaultCardId().toString(),
            sheet.cards().stream().map(card -> new PurchaseChoiceOption(card.id().toString(), card.label(), null, null, null)).toList()));
    }


    public record Sheet(String tab, String document, String checkoutRef, String button, String product, String title, List<String> options, int quantity,
        long orderTotalKrw, long usablePointsKrw, boolean allAvailable, boolean noneAvailable, List<Card> cards,
        UUID defaultCardId, PurchasePointsMode defaultPointsMode, String shipping) {


        /**
         * 배송지 줄의 글자 상한이다. 주소록의 배송지 이름(예: 「집 (기본 배송지)」)만 받는다(스펙 DECISION34). 주소와 연락처는 숫자를 담으므로 숫자가 하나라도
         * 있으면 버린다
         */
        private static final int SHIPPING_LENGTH = 30;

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
            if (!PurchasePaymentEvidence.text(shipping, SHIPPING_LENGTH) || shipping.codePoints().anyMatch(Character::isDigit)
                || shipping.contains("@")) {
                // 확인 정보라 읽지 못해도 주문서를 막지 않는다. 결제 직전 대조에 쓰지 않는다
                shipping = null;
            }
        }


        public Sheet defaults(PurchasePointsMode mode, UUID card) {
            if (!points(mode).enabled() || card != null && cards.stream().noneMatch(choice -> choice.id().equals(card))) {
                throw new IllegalArgumentException("purchase choice unavailable");
            }
            return new Sheet(tab, document, checkoutRef, button, product, title, options, quantity, orderTotalKrw, usablePointsKrw,
                allAvailable, noneAvailable, cards, card, mode, shipping);
        }


        public PurchasePointChoice points(PurchasePointsMode mode) {
            long points = mode == PurchasePointsMode.ALL ? Math.min(orderTotalKrw, usablePointsKrw) : 0;
            long charge = orderTotalKrw - points;
            boolean available = mode == PurchasePointsMode.ALL ? allAvailable : noneAvailable;
            return new PurchasePointChoice(mode, points, charge, available && (charge == 0 || !cards.isEmpty()));
        }


        public PurchasePaymentEvidence approve(PurchasePointsMode mode, UUID cardId) {
            if (mode == null) {
                throw new IllegalArgumentException("points mode required");
            }
            PurchasePointChoice choice = points(mode);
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
