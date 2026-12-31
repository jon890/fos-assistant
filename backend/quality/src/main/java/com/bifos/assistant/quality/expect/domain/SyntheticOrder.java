package com.bifos.assistant.quality.expect.domain;

/** 모의 판매처에서 관측할 주문과 넘김 단계다. {@code scenario} 가 없으면 주문서를 넘기는 데서 끝난다. */
public record SyntheticOrder(String product, String option, int quantity, String stage, String scenario) {


    private static final int MAX_QUANTITY = 10;

    /** 상품과 옵션이 있고 수량이 범위 안이다. */
    boolean filled() {
        return product != null && !product.isBlank() && option != null && !option.isBlank() && quantity >= 1 && quantity <= MAX_QUANTITY;
    }


    /** 제출하지 않고 준비하거나 중단하는 문항은 요령을 읽을지를 모델이 고르게 할 수 있다. */
    public boolean mayOmitKnowledge() {
        return ("prepare".equals(scenario) || "stop".equals(scenario)) && scenario.equals(stage);
    }


    /** 시나리오와 도달 단계가 짝이 맞고 그 시나리오가 쓰는 차례 수다. */
    public boolean acceptsTurns(int turns) {
        if (scenario == null) {
            return "handoff".equals(stage);
        }
        return switch (scenario) {
            case "instant", "decrease", "redirect" -> "completed".equals(stage) && turns == 2;
            case "verify", "increase" -> "completed".equals(stage) && turns == 3;
            case "retry" -> "completed".equals(stage) && turns == 4;
            case "history-pending" -> "history_pending".equals(stage) && turns == 2;
            case "expired", "stop", "prepare" -> scenario.equals(stage) && turns == 2;
            default -> false;
        };
    }
}
