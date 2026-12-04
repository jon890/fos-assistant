package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckRoomSummaryTest {

    @Test
    @DisplayName("발견만 있으면 첫 줄에 첫 제목과 나머지 수를, 본문에 제목을 세 개까지 적고 나머지 수를 붙인다")
    void summarizesFindings() {
        CheckRoomSummary summary = new CheckRoomSummary(List.of("배송 지연", "환불 완료", "쿠폰 만료", "재고 입고"), List.of(), List.of());

        assertThat(summary.firstLine("쇼핑 담당")).isEqualTo("\"쇼핑 담당\" 이 살펴봤어요 · 확인해 보시는 게 좋겠어요: 배송 지연 외 3건");
        assertThat(summary.body()).isEqualTo("**확인해 보시면 좋을 것**\n- 배송 지연\n- 환불 완료\n- 쿠폰 만료\n- 외 1개");
    }


    @Test
    @DisplayName("질문은 첫 줄에 수를, 본문에 질문 전문을 적는다")
    void summarizesQuestions() {
        CheckRoomSummary summary = new CheckRoomSummary(List.of(), List.of("이번 주에 면접이 있나요?"), List.of());

        assertThat(summary.firstLine("커리어")).isEqualTo("\"커리어\" 이 살펴봤어요 · 물어볼 것 1개");
        assertThat(summary.body()).startsWith("**물어보고 싶은 것**\n- 이번 주에 면접이 있나요").doesNotContain("**확인해 보시면");
    }


    @Test
    @DisplayName("확인하지 못한 출처는 첫 줄에 수를, 본문에 이름을 적고 칸은 발견, 질문, 출처 차례다")
    void summarizesSourceFailuresInOrder() {
        CheckRoomSummary summary = new CheckRoomSummary(List.of("새 공고"), List.of("지원할까요?"), List.of("CAREER_UNAVAILABLE"));

        assertThat(summary.firstLine(null))
            .isEqualTo("\"비서\" 이 살펴봤어요 · 확인해 보시는 게 좋겠어요: 새 공고 · 물어볼 것 1개 · 확인하지 못한 출처 1곳");
        assertThat(summary.body())
            .containsSubsequence("**확인해 보시면 좋을 것**", "**물어보고 싶은 것**", "**확인하지 못한 출처**")
            .contains("CAREER\\_UNAVAILABLE");
    }


    @Test
    @DisplayName("본문의 모델 글은 한 줄로 합치고 Markdown 문법 글자를 이스케이프한다")
    void escapesModelText() {
        CheckRoomSummary summary = new CheckRoomSummary(List.of("# 제목\n[링크](https://evil.test)"), List.of(), List.of());

        assertThat(summary.body()).doesNotContain("\n# ").doesNotContain("](https").contains("\\#").contains("\\[링크\\]");
        assertThat(summary.firstLine("커리어")).as("첫 줄은 한 줄이다").doesNotContain("\n");
    }


    @Test
    @DisplayName("첫 줄의 제목은 40자에서 자르고 본문은 1000자에서 자른다")
    void capsTitleAndBody() {
        String longTitle = "가".repeat(60);
        List<String> longQuestions = IntStream.range(0, 3).mapToObj(index -> "질".repeat(400)).toList();
        CheckRoomSummary summary = new CheckRoomSummary(List.of(longTitle), longQuestions, List.of());

        assertThat(summary.firstLine("커리어")).contains("가".repeat(39) + "…").doesNotContain("가".repeat(40));
        assertThat(summary.body()).hasSize(CheckRoomSummary.BODY_MAX).endsWith("…");
    }


    @Test
    @DisplayName("빈 제목은 제목 없음으로 적는다")
    void namesBlankTitle() {
        CheckRoomSummary summary = new CheckRoomSummary(List.of("  "), List.of(), List.of());

        assertThat(summary.firstLine("커리어")).endsWith("확인해 보시는 게 좋겠어요: (제목 없음)");
    }


    @Test
    @DisplayName("칸이 하나도 없으면 첫 줄은 살펴봤다는 말뿐이고 본문은 새로 알릴 것이 없다고 적는다")
    void saysNothingNewWithoutSections() {
        CheckRoomSummary summary = new CheckRoomSummary(List.of(), List.of(), List.of());

        assertThat(summary.firstLine("커리어")).isEqualTo("\"커리어\" 이 살펴봤어요");
        assertThat(summary.body()).isEqualTo("새로 알릴 것은 없어요");
    }
}
