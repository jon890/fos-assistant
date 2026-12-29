package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 주문서와 선택은 모델이 비교한다. 서버가 보고받은 조건과 시도를 먼저 기록한 호출만 주문을 전송한다. */
public interface PurchaseSubmissions {
    /** @param totalUnread 주문 합계를 읽지 못했는가. 참이면 합계는 배송비를 뺀 상품 금액이고 청구액은 거기서 포인트를 뺀 금액이다 */
    record Order(UUID offerId, long revision, String product, String store, List<String> options, List<String> matchedOptions, int quantity,
        long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Boolean humanConfirms, boolean totalUnread) {
        /** 주문 합계를 읽은 주문이다. */
        public Order(UUID offerId, long revision, String product, String store, List<String> options, List<String> matchedOptions, int quantity,
            long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Boolean humanConfirms) {
            this(offerId, revision, product, store, options, matchedOptions, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, humanConfirms, false);
        }


        public Order {
            options = List.copyOf(options);
            matchedOptions = List.copyOf(matchedOptions);
            if (offerId == null || revision < 1 || product == null || store == null || quantity < 1 || pointsKrw < 0
                || chargeKrw < 0 || orderTotalKrw < chargeKrw) {
                throw new IllegalArgumentException("invalid order");
            }
            pointsKrw = Math.min(pointsKrw, orderTotalKrw);
        }


        /** 승인한 금액과 비교할 금액을 읽었는가. */
        public boolean priced() {
            return !totalUnread || orderTotalKrw > 0;
        }
    }

    record Claim(Long rootId, UUID attempt) {
    }

    final class ConfigurationMismatch extends RuntimeException {
    }

    /** 승인한 금액에 배송비가 얼마 들었는지 몰라, 주문 합계를 읽지 못한 제출은 비교할 수 없다. 이번 시도는 기록하지 않았다. */
    final class TotalRequired extends RuntimeException {
    }

    /** 승인한 뒤 사람에게 넘긴 화면 때문에 아직 이어 가거나 제출할 수 없다. */
    abstract sealed class NotReady extends RuntimeException permits HandedAfterApproval, HandoffOpen, OrdersUnchecked {
    }

    /** 카드를 만든 뒤에 주문서를 돌려받았다. 사람이 거기서 이미 결제했을 수 있어 그 승인으로는 보내지 않는다. */
    final class HandedAfterApproval extends NotReady {
    }

    /** 승인한 뒤 넘긴 화면을 사람이 아직 돌려주지 않았다. */
    final class HandoffOpen extends NotReady {
    }

    /** 구매를 맡긴 뒤 넘긴 화면을 돌려받고 제출하려는 금액으로 주문 내역을 아직 확인하지 않았다. {@link #checkOrders} 로 확인을 시작한다. */
    final class OrdersUnchecked extends NotReady {
        private final Order order;


        public OrdersUnchecked(Order order) {
            this.order = order;
        }


        /** 제출하려던 주문이다. 제출 표시 없는 조작이면 null 이다. */
        public Order order() {
            return order;
        }
    }


    /** 승인한 구매의 화면을 제출 표시 없이 조작해도 되는지 본다. 누르는 단추가 결제 단추인지 서버는 모르므로 {@link #claim} 과 같은 기록을 본다. */
    void requireReady(AgentExecution caller) throws NotReady, SheetHanded;


    /** 같은 사용자의 다른 구매가 제출 중이다. 이번 시도는 기록하지 않았다. */
    final class AnotherSubmitting extends RuntimeException {
    }

    /** 같은 일에서 사람에게 넘긴 주문서가 정리되지 않았거나, 카드에 알리지 않은 닫은 결제가 있다. 이번 시도는 기록하지 않았다. 글은 비서에게 줄 까닭이다. */
    final class SheetHanded extends RuntimeException {
        public SheetHanded(String reason) {
            super(reason);
        }
    }


    /**
     * 제출 직전에 시도를 기록하고 누를 권한을 준다.
     *
     * @return 금액이 올라 사람의 확인을 기다리면 빈 값
     * @throws AnotherSubmitting 같은 사용자의 다른 구매가 제출 중이면
     * @throws SheetHanded 넘긴 주문서로 같은 주문을 이미 결제했을 수 있으면
     */
    Optional<Claim> claim(AgentExecution caller, Bound bound, Order order);


    /**
     * 승인한 금액에 든 배송비를 몰라 {@link #claim} 이 {@link TotalRequired} 로 끝난 제출의 시도를 기록한다. 부르는 쪽이 그 단추가 주문서나 옵션 창만 연다는 판단을 받은
     * 뒤에만 부른다. 나머지 확인과 기록은 {@link #claim} 과 같다. 읽은 상품 금액만으로 이미 승인한 금액보다 크면 사람의 확인을 기다린다.
     */
    Optional<Claim> claimOpening(AgentExecution caller, Bound bound, Order order);


    /**
     * 결제 전 내역 확인을 시작한다. 비서가 내역을 읽어 보고하라는 글을 돌려준다.
     *
     * @param order 제출하려던 주문. 이 금액의 주문이 내역에 있는지 본다. 제출 표시 없는 조작이면 null 이다
     * @throws HandoffOpen 그 사이 사람이 앞 결제 화면을 열어 보는 중이면
     */
    String checkOrders(AgentExecution caller, Order order) throws HandoffOpen;


    /**
     * 고른 카드 없이 사람에게 넘긴 주문서의 결제를 확인했거나 그 결과를 아직 모르거나 할 일로 내렸으면 다시 구매하지 않을 까닭이다. 다시 넘기면 같은
     * 주문을 두 번 결제할 수 있다. 사람이 끝냄이나 그만둠으로 닫은 결제는 {@link #closedPayments} 가 준다. 주문이 없다고 확인돼 주문서를 다시 여는 중이거나, 사람이 그 뒤에 일을 고쳐 다시 시켰으면 비어 있다.
     */
    Optional<String> handedSheetEnded(AgentExecution caller);


    /** 넘긴 주문서가 만료되고 내역에 주문이 없어 다시 여는 중이면 같은 주문으로 이어 갈 방법이다. 아니면 비어 있다. */
    Optional<String> reopeningSheet(AgentExecution caller);


    /** 구매 범위 없이 맡은 일에서 이 실행이 시작하기 전에 확인을 마친 결제의 이름이다. 없으면 비어 있다. */
    Optional<String> confirmedSheets(AgentExecution caller);


    /** 같은 대화의 앞선 일에서 하루 안에 내역으로 결제를 확인한 상품의 이름과 사이트, 금액이다. 없으면 비어 있다. */
    Optional<String> boughtPayments(AgentExecution caller);


    /** 같은 구매에서 사람이 끝냄이나 그만둠으로 닫은 결제와, 다른 상품의 주문을 넘기는 방법이다. 없으면 비어 있다. */
    Optional<String> closedPayments(AgentExecution caller);


    void notSent(AgentExecution caller, Claim claim);


    void sent(AgentExecution caller, Claim claim, String verificationTab);


    /**
     * 누른 뒤 서버가 읽은 화면에서 결제되지 않고 주문서나 옵션 창만 열린 것을 확인했다. 시도 기록을 풀어 같은 승인으로 이어서 제출할 수 있게 한다.
     *
     * @param tab 열린 화면의 탭
     * @return 이어서 제출할 때 쓸 개정. 그 사이 다른 쪽이 그 시도를 정리했으면 빈 값
     */
    Optional<Long> onlyOpened(AgentExecution caller, Claim claim, String tab);


    /** 그 실행의 범위에서 보낸 결제 제출이 결과를 기다리는가(주문 내역 확인 중 등). 늦게 뜬 결제 인증 화면을 결제로 볼지 정한다. */
    boolean awaitingResult(AgentExecution caller);


    /** 보낸 결제의 주문이 내역에 없다고 확인돼 새 후보 카드로 다시 고르는 중인가. 시간이 지나 결과 모름으로 닫혔으면 아니다. */
    boolean reapproving(AgentExecution caller);


    /** 읽은 주문이 이번 주문인지 애매해 승인을 거뒀고 아직 새 카드를 열지 않았으면, 사람에게 먼저 물으라는 글이다. 아니면 비어 있다. */
    Optional<String> maybeOrdered(AgentExecution caller);


    /**
     * 보낸 결제 제출 뒤 늦게 뜨거나 다른 창에 뜬 결제 인증 화면을 그 결제 묶음의 인증 넘기기로 사람에게 넘긴다(사용자 결정 2026-12-15, 2026-12-16 "결제 비밀번호,
     * 키패드, 인증번호만 사람에게 넘긴다").
     *
     * @return 넘겼으면 참. 결과를 기다리는 제출이 없으면 거짓이다
     */
    boolean handVerification(AgentExecution caller, String tab);
}
