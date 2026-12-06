package com.bifos.assistant.memory.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비슷한 주제를 찾는 질의 글을 확인한다(docs/features/memory/memory-capture-rules/design.md 의 「비슷한 주제 막기(PR2)」). */
class MemoryTopicSimilarityTest {

    @Test
    @DisplayName("요약이 있으면 주제와 요약으로 질의를 만든다")
    void queryUsesSummary() {
        assertThat(MemoryTopicSimilarity.queryOf("이사 준비", "1월 15일 이사", "본문은 쓰지 않는다")).isEqualTo("이사 준비 1월 15일 이사");
    }


    @Test
    @DisplayName("요약이 없거나 빈 글이면 본문 앞 200자를 쓴다")
    void queryFallsBackToContentHead() {
        String content = "가".repeat(150) + "😀".repeat(100);

        String query = MemoryTopicSimilarity.queryOf("긴 글", " ", content);

        assertThat(query).startsWith("긴 글 가");
        assertThat(query.codePointCount(0, query.length())).isEqualTo("긴 글 ".length() + 200);
        assertThat(MemoryTopicSimilarity.queryOf("짧은 글", null, "본문")).isEqualTo("짧은 글 본문");
    }
}
