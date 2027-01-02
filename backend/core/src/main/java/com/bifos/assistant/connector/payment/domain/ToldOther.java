package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 사용자가 다른 주문이라고 고른 주문들이다. 두 번째 읽을 때는 시각이나 금액이 다르게 적힐 수 있어 주문 번호로만 알아본다.
 *
 * @param numbers 고른 주문의 번호. {@link #plain} 의 꼴이다
 * @param numberless 번호가 보이지 않던 주문이 있는가
 */
public record ToldOther(Set<String> numbers, boolean numberless) {

    public ToldOther {
        numbers = numbers.stream().map(ToldOther::plain).collect(Collectors.toUnmodifiableSet());
    }


    /** 번호를 글자와 숫자만 남긴 꼴이다. 목록과 상세가 같은 번호를 하이픈이나 대소문자만 다르게 보일 수 있다. */
    private static String plain(String number) {
        String letters = PaymentOrderMatch.normalize(number);
        return letters.isEmpty() ? number.strip() : letters;
    }


    /** 고른 주문의 줄인가. 어느 내역의 줄이든 번호가 같으면 그 주문이다. */
    public boolean includes(PaymentOrderReport.Line line) {
        return line.orderKey() != null && numbers.contains(plain(line.orderKey()));
    }


    /**
     * 고른 주문이 아닌 것이 분명한 줄인가. 고른 주문은 마지막 결제보다 앞서 읽은 것이라, 시각이 보이면 그 결제를 보낸 뒤의 줄이어야 한다. 비서가 번호를 다르게 읽을 수 있어 번호가
     * 달라도 앞선 줄은 받지 않는다. 시각이 보이지 않으면 주문 내역의 번호로 가린다. 결제 내역의 번호는 주문 번호와 다를 수 있어 쓰지 않는다.
     */
    public boolean apartFrom(PaymentOrderReport.Line line, Instant lastSentAt) {
        if (line == null || includes(line)) {
            return false;
        }
        if (line.orderedAt() != null) {
            return !line.orderedAt().truncatedTo(ChronoUnit.MINUTES).isBefore(lastSentAt.truncatedTo(ChronoUnit.MINUTES));
        }
        return !numberless && line.source() == PaymentOrderReport.Source.ORDERS && line.orderKey() != null && !line.orderKey().isBlank();
    }
}
