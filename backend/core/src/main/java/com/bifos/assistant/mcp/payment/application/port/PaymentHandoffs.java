package com.bifos.assistant.mcp.payment.application.port;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 결제 넘기기 도구 둘이 결제 묶음을 다루는 포트다. 구현은 {@code connector.payment} 가 갖는다(docs/features/connectors/payment-handoff/design.md 의
 * 「비서가 부르는 도구」). 인자의 글은 모델이 화면에서 읽은 값이라 구현이 봉인해 둔다.
 */
public interface PaymentHandoffs {

    /**
     * 그 탭으로 결제 넘기기를 열고 묶음을 만들거나 이어 붙인다.
     *
     * @return 비서에게 돌려줄 글. 다시 연 주문서가 처음과 다르면 다른 점을 말한다
     */
    Opened open(Long userId, Long originExecutionId, String tab, Stage stage, Order order);


    /**
     * 카드를 띄우기 전에 주문서를 거절할 구매인지만 본다. 카드와 묶음은 바꾸지 않는다.
     *
     * @param tab 넘길 탭. 같은 실행이 이 탭에서 앞서 넘긴 결제도 본다
     * @return 거절할 구매면 비서에게 돌려줄 까닭
     */
    Optional<Refusal> refusal(Long userId, Long originExecutionId, String tab, Order order);


    /** 결제라고 밝히지 않은 넘기기를 거절할 까닭이다. 같은 실행이 이 탭에서 앞서 결제를 넘겼으면, 앞 결제를 보이지 않는 카드로 주문서를 또 넘기지 않게 막는다. */
    Optional<Refusal> undeclaredRefusal(Long userId, Long originExecutionId, String tab);


    /**
     * 화면 조작이 결제 단추 앞(사람 몫 까닭 {@code payment})에서 멈춰 넘긴 카드를 주문서 묶음으로 만든다. 넘긴 카드가 없으면 거절할
     * 구매인지만 본다.
     *
     * @param order 비서가 화면에서 읽은 주문서 요약. 없으면 null
     * @return 사람이 이미 마쳤거나 그만둔 구매면 거절할 까닭이 있고 열린 카드는 닫는다. 다시 연 주문서가 처음과 다르면 다른 점이 있다
     */
    HumanStep humanStep(Long userId, Long originExecutionId, String tab, Order order);


    /**
     * 비서가 읽은 주문 내역을 받는다.
     *
     * @param lookupId 서버가 준 내역 읽기 번호. 없으면 대화의 "다시 찾기" 다
     * @return 비서가 할 일 하나를 말하는 글
     */
    String report(Long userId, Long originExecutionId, UUID lookupId, Report report);


    /**
     * 내역의 주문이 방금 결제한 것인지 물은 데에 사용자가 대화에서 답한 것을 받는다.
     *
     * @param samePayment 방금 결제한 주문이 맞다는 답인가. 거짓이면 다른 주문이고 새로 사려는 것이다
     * @return 비서가 할 일 하나를 말하는 글
     */
    String answered(Long userId, Long originExecutionId, boolean samePayment);


    /** 넘기는 화면이다. */
    enum Stage {
        /** 결제 단추 앞 주문서다. */
        ORDER_SHEET,
        /** 결제 단추를 누른 뒤 따로 남은 본인 확인 화면이다. */
        VERIFY
    }

    /**
     * 넘기기를 거절한 결과다.
     *
     * @param stopped 사용자가 그만둔 구매인가. 참이면 다시 넘기는 방법을 안내하지 않는다
     * @param message 비서에게 돌려줄 까닭
     */
    record Refusal(boolean stopped, String message) {

        /** 그만둔 구매가 아닌 까닭으로 거절했다. */
        public static Refusal of(String message) {
            return new Refusal(false, message);
        }
    }

    /**
     * 화면 조작이 멈춰 넘긴 결과다.
     *
     * @param refusal 넘기지 않은 까닭. 넘겼으면 null
     * @param differences 처음 주문서와 다른 점과, 서버가 아직 확인하는 앞 결제. 비서에게 함께 알린다. 없으면 null
     */
    record HumanStep(Refusal refusal, String differences) {

        public static final HumanStep HANDED = new HumanStep(null, null);
    }

    /**
     * 화면에 보이는 주문서 요약이다. 보이지 않는 값은 null 이다.
     *
     * @param options 옵션이 없는 상품이면 빈 목록이다
     * @param differentOrder 비서가 사용자가 닫았거나 내역에서 확인한 결제와 다른 상품의 주문이라고 밝혔는가. 서버는 상품 이름을 비교하지 않고 이 판단을 따른다
     */
    record Order(String siteName, String product, List<String> options, Integer quantity, Long amountKrw, boolean differentOrder) {

        public Order(String siteName, String product, List<String> options, Integer quantity, Long amountKrw) {
            this(siteName, product, options, quantity, amountKrw, false);
        }


        public Order {
            options = options == null ? null : List.copyOf(options);
        }
    }

    /**
     * 비서가 읽은 내역이다.
     *
     * @param readable 지시한 내역을 모두 읽었는가
     * @param ordersReadable 주문 내역을 읽었는가. 지시가 따로 적으라고 하지 않았으면 null
     * @param paymentsReadable 결제 내역을 읽었는가. 지시가 따로 적으라고 하지 않았으면 null
     * @param emptyHistories 줄이 없는 내역을 비었다고 본 근거
     */
    record Report(boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable, List<EmptyHistory> emptyHistories) {

        public Report {
            orders = List.copyOf(orders);
            emptyHistories = List.copyOf(emptyHistories);
        }
    }

    /**
     * 줄이 없는 내역을 비었다고 본 근거다. {@code source} 는 {@code PAYMENTS} 나 {@code ORDERS} 다.
     *
     * @param seenText 화면이 내역에 대해 보인 글. 적지 않았으면 null
     * @param viewedRange 본 기간과 걸러 보는 조건. 적지 않았으면 null
     * @param site 그 내역을 읽은 사이트. 적지 않았으면 null
     */
    record EmptyHistory(String source, String seenText, String viewedRange, String site) {
        public EmptyHistory(String source, String seenText, String viewedRange) {
            this(source, seenText, viewedRange, null);
        }
    }

    /**
     * 내역 한 줄이다. {@code source} 는 {@code PAYMENTS} 나 {@code ORDERS} 다.
     *
     * @param timeZoneShown 화면에 {@code orderedAt} 의 시간대가 적혀 있었는가. 거짓이면 화면의 시각을 서비스 시간대로 읽은 값이다
     * @param site 그 줄을 읽은 사이트. 적지 않았으면 null
     */
    record Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, String source, String status, String orderKey, List<String> options, String amountKind, boolean timeZoneShown, String site) {
        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, String source, String status) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, null, null, null);
        }


        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, String source, String status, String orderKey, List<String> options, String amountKind) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, orderKey, options, amountKind, false);
        }


        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, String source, String status, String orderKey, List<String> options, String amountKind, boolean timeZoneShown) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, orderKey, options, amountKind, timeZoneShown, null);
        }


        public Line {
            options = options == null ? null : List.copyOf(options);
        }
    }

    /**
     * 넘기기를 연 결과다.
     *
     * @param refusal 넘기기 카드를 열지 않은 까닭. 열었으면 null
     * @param message 카드를 연 뒤 비서에게 돌려줄 글. 열지 않았으면 거절한 까닭이다
     */
    record Opened(Refusal refusal, String message) {

        public static Opened handed(String message) {
            return new Opened(null, message);
        }


        public static Opened refused(Refusal refusal) {
            return new Opened(refusal, refusal.message());
        }


        public boolean opened() {
            return refusal == null;
        }
    }
}
