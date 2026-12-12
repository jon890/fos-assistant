package com.bifos.assistant.runtime.domain;

/** Token counts reported by Hermes. Any field may be null when the provider omits it. */
public record TokenUsage(
    Long inputTokens, Long cachedInputTokens, Long outputTokens, Long totalTokens) {

    public static TokenUsage empty() {
        return new TokenUsage(null, null, null, null);
    }


    /** 두 사용량을 칸마다 더한다. 한쪽이 비면 다른 쪽 값을 쓴다. 이어 붙은 두 run 의 사용량을 한 실행 줄에 남길 때 쓴다. */
    public TokenUsage plus(TokenUsage other) {
        if (other == null) {
            return this;
        }
        return new TokenUsage(sum(inputTokens, other.inputTokens), sum(cachedInputTokens, other.cachedInputTokens),
            sum(outputTokens, other.outputTokens), sum(totalTokens, other.totalTokens));
    }


    private static Long sum(Long a, Long b) {
        if (a == null) {
            return b;
        }
        return b == null ? a : a + b;
    }
}
