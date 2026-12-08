package com.bifos.assistant.orchestration.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 질문 카드 답으로 이어 갈 때 맡은 에이전트에게 주는 기억 안내의 글을 고정한다(docs/features/agent/delegated-ask/design.md 의 질문 카드 답에서 넓힌 선호인지 알리는 표 줄).
 *
 * <p>모델이 실제로 그 말을 적는지는 품질 묶음 {@code delegated-ask} 의 {@code memorySource} 가 본다. 그 묶음이 찾는 말과 안내의 말이 어긋나지 않게 한다.
 */
class DelegatedAsksRememberHintTest {

    @Test
    @DisplayName("요약 칸이 있는 기억 도구를 써도 요약 한 줄과 본문에 ‘질문 카드에서 고름’ 이라는 말을 그대로 넣으라고 안내한다")
    void asksExactSourceWordsInSummaryAndContent() {
        assertThat(DelegatedAsks.REMEMBER_HINT)
            .contains("요약 한 줄(summary, 별도 요약 칸이 없으면 요약에 쓰일 제목)과 본문에 ‘질문 카드에서 고름’이라는 말을 그대로 넣는다")
            .doesNotContain("별도 요약 칸이 없는 문서는");
    }
}
