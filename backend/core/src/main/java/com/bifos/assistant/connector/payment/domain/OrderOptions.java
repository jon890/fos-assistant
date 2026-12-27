package com.bifos.assistant.connector.payment.domain;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 같은 때에 상품과 금액이 같은 주문이 둘 이상 보일 때, 승인한 주문과 견줄 내역의 줄들이다. 옵션 표기를 읽는 일은 판정 모델이 맡고 서버는 답이 어긋나지 않았는지만 본다.
 *
 * @param approved 고른 주문의 승인한 값이다. 어느 주문인지 모르면 null 이다
 * @param matchedLine 이번 주문이라고 고른 줄의 번호(1부터)
 * @param lines 고른 줄과 똑같아 보이는 줄들이다. 줄 번호로 찾고 고른 줄도 들어 있다
 */
public record OrderOptions(Item approved, int matchedLine, Map<Integer, Item> lines) {

    public enum Answer {
        SAME,
        DIFFERENT,
        UNSURE
    }

    public record Item(String product, List<String> options, Integer quantity) {

        /** 띄어쓰기와 기호만 정리한 옵션과 수량이 모두 보이고 똑같은가. */
        private boolean equalTo(Item other) {
            return shown() && other.shown() && quantity.equals(other.quantity) && normalized().equals(other.normalized());
        }


        private boolean shown() {
            return options != null && quantity != null;
        }


        private List<String> normalized() {
            return options.stream().map(PaymentOrderMatch::normalize).sorted().toList();
        }


        private boolean otherQuantity(Item other) {
            return quantity != null && other.quantity != null && !Objects.equals(quantity, other.quantity);
        }
    }


    /** 고른 줄은 같고 나머지는 모두 다르다는 답만 받는다. 줄이 빠졌거나 모르겠음이 있거나 보이는 값과 어긋난 답은 받지 않는다. */
    public boolean apart(Map<Integer, Answer> answers) {
        return lines.entrySet().stream().allMatch(entry -> {
            var line = entry.getValue();
            return entry.getKey() == matchedLine ? answers.get(entry.getKey()) == Answer.SAME && !approved.otherQuantity(line)
                : answers.get(entry.getKey()) == Answer.DIFFERENT && !approved.equalTo(line) && !lines.get(matchedLine).equalTo(line);
        });
    }
}
