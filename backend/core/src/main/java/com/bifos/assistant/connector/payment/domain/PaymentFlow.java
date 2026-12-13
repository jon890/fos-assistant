package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제 묶음의 상태다. 묶음 첫 줄의 {@code payment_flow} 칸에 봉인한다. 칸의 뜻은
 * docs/features/connectors/payment-handoff/design.md 의 「결제 묶음과 승인값의 보관」 이 갖는다. 바꾸는 메서드는 새 값을 돌려준다.
 *
 * @param scope 묶음을 이어 갈 일
 * @param orderSince 주문을 찾는 하한. 묶음이 끝날 때까지 바꾸지 않는다
 * @param orderSheet 주문서 넘기기에서 처음 보고한 주문서 요약. 없으면 null
 * @param sheet 지금 넘긴 주문서의 요약. 없으면 null
 * @param attemptActionId 지금 시도의 승인 줄 번호. 주문서 묶음과 새 승인 카드를 기다리는 동안은 null
 * @param retried 지금 시도에서 다시 누르기나 다시 열기를 했는가
 * @param checkFrom {@code CHECKING} 에 들어온 길. 그 밖의 상태에서는 null
 * @param reapprovalCard {@code REAPPROVING} 에서 새 승인 카드가 묶음에 붙었는가
 * @param lookup 내역을 기다리면 그 요청. 아니면 null
 * @param wrapClicks 이번 {@code WRAPPING} 에서 카드 없이 누른 팝업 거절 단추 수. 다른 상태로 가면 0 이다
 */
public record PaymentFlow(PaymentKind kind, Scope scope, Instant orderSince, PaymentSheet orderSheet, PaymentSheet sheet, Long attemptActionId,
    boolean retried, PaymentPhase phase, PaymentEntry checkFrom, boolean reapprovalCard, Lookup lookup, int wrapClicks) {


    private static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public PaymentFlow {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(scope);
        Objects.requireNonNull(orderSince);
        Objects.requireNonNull(phase);
    }


    /** 인증 넘기기로 시작한 묶음이다. 첫 시도는 묶음 첫 줄인 승인 줄이다. */
    public static PaymentFlow authentication(Scope scope, Instant firstClaim, long approvalActionId) {
        return new PaymentFlow(PaymentKind.AUTH, scope, firstClaim, null, null, approvalActionId, false, PaymentPhase.HANDED, null, false, null, 0);
    }


    /** 주문서 넘기기로 시작한 묶음이다. 요약이 없으면(사람 몫 멈춤) {@code sheet} 가 null 이다. */
    public static PaymentFlow orderSheet(Scope scope, Instant handedAt, PaymentSheet sheet) {
        return new PaymentFlow(PaymentKind.ORDER_SHEET, scope, handedAt, sheet, sheet, null, false, PaymentPhase.HANDED, null, false, null, 0);
    }


    /** 묶음을 이어 갈 일이다. 맡긴 일이면 그 하위 작업, 없으면 대화의 기본 비서다. */
    public record Scope(Long subtaskId, Long conversationId) {

        public Scope {
            if (subtaskId == null && conversationId == null) {
                throw new IllegalArgumentException("payment scope needs a subtask or a conversation");
            }
        }
    }

    /**
     * 기다리는 내역 읽기 요청이다.
     *
     * @param withinResubmit 내역 읽기를 시작할 때 넘긴 때에서 다시 누를 수 있는 시간 안이었는가
     */
    public record Lookup(UUID lookupId, Set<PaymentOrderReport.Source> sources, PaymentEntry entry, Instant startedAt, boolean withinResubmit) {

        public Lookup {
            Objects.requireNonNull(lookupId);
            sources = Set.copyOf(sources);
            Objects.requireNonNull(entry);
            Objects.requireNonNull(startedAt);
        }


        public Lookup entered(PaymentEntry next) {
            return new Lookup(lookupId, sources, next, startedAt, withinResubmit);
        }
    }


    /** 다른 상태로 옮긴다. 판단 길과 내역 요청은 비운다. */
    public PaymentFlow withPhase(PaymentPhase next) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, next, null, reapprovalCard && next == PaymentPhase.REAPPROVING, null, 0);
    }


    /** 화면 판단을 시작한다. */
    public PaymentFlow checking(PaymentEntry from) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.CHECKING, Objects.requireNonNull(from), false, null, 0);
    }


    /** 판단 중에 온 마침 단추로 들어온 길만 바꾼다. */
    public PaymentFlow finishedWhileChecking() {
        if (phase == PaymentPhase.CHECKING) {
            return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, PaymentEntry.FINISH, reapprovalCard, lookup, 0);
        }
        if (phase == PaymentPhase.LOOKUP && lookup != null) {
            return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup.entered(PaymentEntry.FINISH), 0);
        }
        return this;
    }


    /** 내역 읽기를 시작한다. */
    public PaymentFlow lookingUp(Lookup request) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.LOOKUP, null, false, Objects.requireNonNull(request), 0);
    }


    /** 다시 누르기나 다시 열기를 시작한다. 이 시도에서 다시 하지 못하게 표시한다. */
    public PaymentFlow retrying(PaymentPhase next) {
        if (next != PaymentPhase.RESUBMITTING && next != PaymentPhase.REOPENING) {
            throw new IllegalArgumentException("retry phase");
        }
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, true, next, null, false, null, 0);
    }


    /** 새 승인 카드를 기다린다. 지금 시도의 승인 줄은 비운다. */
    public PaymentFlow reapproving() {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, null, false, PaymentPhase.REAPPROVING, null, false, null, 0);
    }


    /** 새 승인 카드의 준비값이 묶음에 붙었다. */
    public PaymentFlow cardAttached() {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, null, false, PaymentPhase.REAPPROVING, null, true, null, 0);
    }


    /** 새 승인 카드의 승인 줄이 생겼다. 새 시도라 다시 누르기 표시를 비운다. */
    public PaymentFlow attempt(long approvalActionId) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, approvalActionId, false, phase, null, reapprovalCard, null, 0);
    }


    /** 새 주문서 넘기기가 생겼다. 새 요약이 있으면 지금 요약을 바꾼다. */
    public PaymentFlow handed(PaymentSheet next) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, next == null ? sheet : next, attemptActionId, retried, PaymentPhase.HANDED, null, false, null, 0);
    }


    /** 이번 {@code WRAPPING} 에서 팝업 거절 단추를 한 번 더 눌렀다. */
    public PaymentFlow wrapClicked() {
        if (phase != PaymentPhase.WRAPPING) {
            throw new IllegalStateException("not wrapping");
        }
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup,
            wrapClicks + 1);
    }


    public String write() {
        return JSON.writeValueAsString(this);
    }


    public static PaymentFlow read(String raw) {
        return JSON.readValue(raw, PaymentFlow.class);
    }
}
