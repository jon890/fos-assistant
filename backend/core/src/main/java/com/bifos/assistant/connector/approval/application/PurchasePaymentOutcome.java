package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorRecovery;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PurchasePaymentOutcome {
    static final String AUTH = "payment_auth";
    private static final String OPTIONS_NOTICE = "포인트와 카드 설정을 바꾸는 단계에서 멈췄어요. 열린 주문서에서 적용값을 확인해 주세요.";


    /** 플러그인이 알린 결과 상태다. 모르는 상태는 {@code OTHER} 이고 결과를 모르는 것으로 본다. 상수 이름이 플러그인이 보내는 글이다. */
    private enum PaymentStatus {
        CONFIRMED,
        AUTH_REQUIRED,
        CHANGED,
        OTHER;


        static PaymentStatus of(String word) {
            for (PaymentStatus value : values()) {
                if (value != OTHER && value.name().equals(word)) {
                    return value;
                }
            }
            return OTHER;
        }
    }


    static void settle(ConnectorAction action, ConnectorActionExecution row, PurchasePaymentEvidence approved,
        CallResult result, ConnectorActionBodies bodies, Instant now) {
        JsonNode body = result != null && result.ok() ? result.result() : null;
        PaymentStatus status = body == null ? PaymentStatus.OTHER : PaymentStatus.of(text(body, "status"));
        boolean claimed = row.consumedAt() != null;
        if (claimed && status == PaymentStatus.CONFIRMED && confirmed(body, approved)) {
            recordConfirmed(action, bodies, now);
        } else if (claimed && status == PaymentStatus.AUTH_REQUIRED) {
            row.releaseClaimedTicket();
            action.awaitHuman(AUTH, Duration.ofMinutes(30), now);
            action.handOff(ActionHandoff.open(HandoffNeed.PAYMENT_AUTH, approved.tab(), now));
            bodies.noteHandoff(action, "인증 뒤에 주문이 확인되면 결제 완료로 표시해요.");
        } else if (status == PaymentStatus.CHANGED && !claimed) {
            bodies.fail(action, ConnectorCheckoutOutcome.AMOUNT_CHANGED, amounts(body, approved), now);
        } else if (claimed) {
            bodies.unknown(action, "결제 결과를 확인하지 못했어요. 열린 탭과 주문 내역을 확인해 주세요.", now);
            action.handOff(ActionHandoff.open(HandoffNeed.TAB_CHECK, approved.tab(), now));
        } else if (optionsTouched(body)) {
            bodies.fail(action, "purchase_unsubmitted",
                new ConnectorErrorDetail("PURCHASE_UNSUBMITTED_AFTER_OPTIONS", Map.of(), null).toStored(), now);
            action.handOff(ActionHandoff.open(HandoffNeed.PAYMENT, approved.tab(), now));
            bodies.noteHandoff(action, OPTIONS_NOTICE);
        } else {
            stop(action, approved.tab(), bodies, now);
        }
    }


    static boolean confirmed(JsonNode result, PurchasePaymentEvidence approved) {
        return result != null && PaymentStatus.of(text(result, "status")) == PaymentStatus.CONFIRMED
            && approved.document().equals(text(result, "document"))
            && approved.checkoutRef().equals(text(result, "checkoutRef"))
            && PurchasePaymentEvidence.token(text(result, "orderRef"), 128);
    }


    static void recordConfirmed(ConnectorAction action, ConnectorActionBodies bodies, Instant now) {
        bodies.succeed(action, "{\"status\":\"PURCHASE_CONFIRMED\"}", now);
    }


    static void endAuthentication(ConnectorAction action, ConnectorActionBodies bodies, Instant now) {
        action.resume(now);
        bodies.unknown(action, "인증 뒤 주문 결과를 확인하지 못했어요. 주문 내역을 확인해 주세요.", now);
        var auth = action.handoff();
        if (auth != null) {
            auth.close(now, HandoffOutcome.UNAVAILABLE);
            action.handOff(ActionHandoff.open(HandoffNeed.TAB_CHECK, auth.tab(), now));
        }
    }


    static void stop(ConnectorAction action, String tab, ConnectorActionBodies bodies, Instant now) {
        bodies.fail(action, "purchase_unsubmitted", "결제 조건을 확인하지 못해 멈췄어요. 열린 주문서를 확인해 주세요.", now);
        action.handOff(ActionHandoff.open(HandoffNeed.PAYMENT, tab, now));
    }


    private static String text(JsonNode object, String name) {
        var value = object.path(name);
        return value.isString() ? value.stringValue() : null;
    }


    private static String amounts(JsonNode body, PurchasePaymentEvidence approved) {
        var amount = body.path("orderTotalKrw");
        var charge = body.path("chargeKrw");
        if (!amount.isIntegralNumber() || !amount.canConvertToLong() || !PurchasePaymentEvidence.amount(amount.longValue())
            || !charge.isIntegralNumber() || !charge.canConvertToLong() || !PurchasePaymentEvidence.amount(charge.longValue())
            || amount.longValue() == approved.orderTotalKrw() && charge.longValue() == approved.chargeKrw()) {
            return new ConnectorErrorDetail(changedCode(body, "PURCHASE_CONDITIONS_CHANGED"), Map.of(), ConnectorRecovery.RECHECK).toStored();
        }
        return new ConnectorErrorDetail(changedCode(body, "PURCHASE_AMOUNT_CHANGED"), Map.of("approved_order_krw", approved.orderTotalKrw(),
            "current_order_krw", amount.longValue(), "approved_charge_krw", approved.chargeKrw(), "current_charge_krw", charge.longValue()),
            ConnectorRecovery.RECHECK).toStored();
    }


    private static String changedCode(JsonNode result, String code) {
        return optionsTouched(result) ? code + "_AFTER_OPTIONS" : code;
    }


    private static boolean optionsTouched(JsonNode result) {
        return result != null && result.path("paymentOptionsTouched").isBoolean() && result.path("paymentOptionsTouched").booleanValue();
    }
}
