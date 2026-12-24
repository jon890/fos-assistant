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
     * 화면 조작이 결제 단추 앞(사람 몫 까닭 {@code payment})에서 멈춰 넘긴 카드를 요약 없는 주문서 묶음으로 만든다. 넘긴 카드가 없으면 거절할
     * 구매인지만 본다.
     *
     * @return 사람이 이미 마쳤거나 그만둔 구매면 비서에게 돌려줄 까닭. 열린 카드는 닫는다. 그 밖에는 빈 값
     */
    Optional<String> humanStep(Long userId, Long originExecutionId, String tab);


    /**
     * 비서가 읽은 주문 내역을 받는다.
     *
     * @param lookupId 서버가 준 내역 읽기 번호. 없으면 대화의 "다시 찾기" 다
     * @return 비서가 할 일 하나를 말하는 글
     */
    String report(Long userId, Long originExecutionId, UUID lookupId, boolean readable, List<Line> orders);


    String report(Long userId, Long originExecutionId, UUID lookupId, boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable);


    /** 넘기는 화면이다. */
    enum Stage {
        /** 결제 단추 앞 주문서다. */
        ORDER_SHEET,
        /** 결제 단추를 누른 뒤 따로 남은 본인 확인 화면이다. */
        VERIFY
    }

    /** 화면에 보이는 주문서 요약이다. 보이지 않는 값은 null 이다. */
    record Order(String siteName, String product, List<String> options, Integer quantity, Long amountKrw) {

        public Order {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    /** 내역 한 줄이다. {@code source} 는 {@code PAYMENTS} 나 {@code ORDERS} 다. */
    record Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, String source, String status, String orderKey, List<String> options, String amountKind) {
        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, String source, String status) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, null, null, null);
        }


        public Line {
            options = options == null ? null : List.copyOf(options);
        }
    }

    /**
     * 넘기기를 연 결과다.
     *
     * @param opened 넘기기 카드를 열었는가. 거짓이면 {@code message} 가 까닭이다
     */
    record Opened(boolean opened, String message) {
    }
}
