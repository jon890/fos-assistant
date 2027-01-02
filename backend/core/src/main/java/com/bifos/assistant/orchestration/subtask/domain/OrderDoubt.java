package com.bifos.assistant.orchestration.subtask.domain;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 주문 내역의 주문이 이번 주문인지 묻는 질문이다. 묻는 주문과 선택지는 서버가 적는다. 사용자가 카드에서 직접 고른 답만 결제 쪽이 근거로 쓰고, 글로 쓴 답이나 비서가 넘긴 답은 쓰지 않는다
 * (docs/features/connectors/purchase-flow/design.md 의 「화면을 돌려받은 뒤의 내역 확인」).
 *
 * @param question 그 질문의 자리
 * @param checkId 애매하다고 본 내역 확인의 번호
 * @param picked 사용자가 카드에서 고른 선택지. 답하기 전이거나 다른 길로 답했으면 null 이다
 */
public record OrderDoubt(int question, UUID checkId, Answer picked) {


    private static final String LEAD = "주문 내역에 아래 주문이 있어요. 이 가운데 이번 주문이 있나요?";
    static final String REASON = "확실하지 않으면 결제하지 않아요. 주문 내역에서 먼저 확인해 주세요.";

    /** 사용자가 고를 수 있는 답이다. 결제 승인이 아니다. */
    public enum Answer {
        SAME("이번 주문이 있어요"),
        OTHER("모두 다른 주문이에요"),
        UNSURE("모르겠어요");


        private final String label;


        Answer(String label) {
            this.label = label;
        }


        public String label() {
            return label;
        }
    }


    public static OrderDoubt asked(int question, UUID checkId) {
        return new OrderDoubt(question, checkId, null);
    }


    /** 묻는 문장이다. 주문마다 한 줄을 쓴다. */
    public static String text(List<String> orders) {
        return orders.stream().map(order -> "\n- " + order).collect(Collectors.joining("", LEAD, ""));
    }


    /** 미리 골라 보이는 것은 결제하지 않는 쪽이다. */
    static List<AskContent.Option> options() {
        return List.of(Answer.values()).stream().map(answer -> new AskContent.Option(answer.label(), null, null, answer == Answer.UNSURE)).toList();
    }


    OrderDoubt picked(List<String> values, List<Integer> selected) {
        Integer index = selected != null && selected.size() == 1 ? selected.getFirst() : null;
        Answer[] options = Answer.values();
        if (index == null || index < 0 || index >= options.length || !values.equals(List.of(options[index].label()))) {
            return asked(question, checkId);
        }
        return new OrderDoubt(question, checkId, options[index]);
    }
}
