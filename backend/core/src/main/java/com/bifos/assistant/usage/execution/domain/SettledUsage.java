package com.bifos.assistant.usage.execution.domain;

import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import java.util.List;

/**
 * 끝난 실행의 금액을 셀 사용량이다(ADR-20261224 / cost-settlement).
 *
 * @param basis 무엇으로 셌는지
 * @param tokens 실행 줄에 적을 토큰
 * @param calls 하나씩 환산해 더할 사용량. 금액을 셀 수 없으면 비어 있다
 */
public record SettledUsage(CostBasis basis, TokenUsage tokens, List<TokenUsage> calls) {

    /**
     * 전체 사용량과 본 session 의 왕복 가운데 셀 것을 고른다.
     *
     * <p>전체 사용량이 없으면 왕복이 완전해 보여도 일부로 둔다. 빈 답을 다시 물어 턴이 둘인 실행은 첫 턴만으로도 완전해 보인다.
     * 전체 사용량이 있어도 왕복의 합이 그보다 적으면 빠진 턴이 있는 것이라 전체 사용량으로 센다. 반대로 합이 입력이나 출력에서 전체를 넘으면 전체
     * 사용량에 빠진 호출이 있는 것이라, 종료 표식이 없어도 받은 왕복으로 센다. 다시 물은 run 이 끊기면 첫 run 의 사용량만 남는다.
     *
     * <p>합이 전체와 똑같으면 종료 표식이 없어도 빠진 호출이 없다. 캐시 양을 모르는 전체 사용량은 캐시 할인 전 금액이 되므로, 더 올 왕복이 있으면 받은
     * 왕복의 금액만 적고 기다린다.
     *
     * @param total Hermes 가 준 전체 사용량. 없으면 null 이고, 입력이나 출력이 비면 없는 것으로 본다
     * @param calls 받은 왕복의 사용량
     * @param complete 받은 왕복의 모든 턴이 빠짐없는가
     * @param expecting 왕복이 더 올 수 있는가
     */
    public static SettledUsage choose(TokenUsage total, List<TokenUsage> calls, boolean complete, boolean expecting) {
        List<TokenUsage> reported = calls.stream().filter(SettledUsage::isReported).toList();
        TokenUsage sum = sum(reported);
        if (isReported(total)) {
            boolean covers = !reported.isEmpty() && complete
                && sum.inputTokens() >= total.inputTokens() && sum.outputTokens() >= total.outputTokens();
            boolean same = total.inputTokens().equals(sum.inputTokens()) && total.outputTokens().equals(sum.outputTokens());
            if (covers || same && !reported.isEmpty()) {
                return new SettledUsage(CostBasis.COMPLETE_CALLS, sum, reported);
            }
            boolean exceeds = !reported.isEmpty()
                && (sum.inputTokens() > total.inputTokens() || sum.outputTokens() > total.outputTokens());
            if (exceeds) {
                return new SettledUsage(CostBasis.PARTIAL_CALLS, sum, reported);
            }
            return expecting && total.cachedInputTokens() == null && total.inputTokens() > 0
                ? new SettledUsage(CostBasis.AWAITING_CALLS, total, reported)
                : new SettledUsage(CostBasis.TOTAL_USAGE, total, List.of(total));
        }
        if (reported.isEmpty()) {
            return new SettledUsage(CostBasis.NO_USAGE, total == null ? TokenUsage.empty() : total, List.of());
        }
        return new SettledUsage(CostBasis.PARTIAL_CALLS, sum, reported);
    }


    private static boolean isReported(TokenUsage usage) {
        return usage != null && usage.inputTokens() != null && usage.outputTokens() != null;
    }


    /** 캐시 양은 아는 호출의 것만 더하고, 아는 호출이 없으면 비운다. 합계는 입력과 출력의 합이다. */
    private static TokenUsage sum(List<TokenUsage> calls) {
        TokenUsage sum = calls.stream().reduce(TokenUsage.empty(), TokenUsage::plus);
        return calls.isEmpty()
            ? sum
            : new TokenUsage(sum.inputTokens(), sum.cachedInputTokens(), sum.outputTokens(), sum.inputTokens() + sum.outputTokens());
    }
}
