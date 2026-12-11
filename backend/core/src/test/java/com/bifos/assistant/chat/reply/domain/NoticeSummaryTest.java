package com.bifos.assistant.chat.reply.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NoticeSummaryTest {

    @Test
    @DisplayName("답 맨 끝 줄의 요약 표지를 떼어 요약으로 주고, 남은 답의 끝 공백을 지운다")
    void splitsLastLine() {
        NoticeSummary split = NoticeSummary.split("오늘 정리했어요.\n\n<notice> 새 채용 공고 3건, 마감 임박 1건 </notice>\n\n");

        assertThat(split.text()).isEqualTo("오늘 정리했어요.");
        assertThat(split.summary()).isEqualTo("새 채용 공고 3건, 마감 임박 1건");
    }


    @Test
    @DisplayName("요약 줄 뒤에 멈춘 일 표지나 선택 카드가 와도 요약 줄만 떼고 뒤 표지는 그대로 둔다")
    void splitsBeforeTrailingMarkers() {
        NoticeSummary done = NoticeSummary.split("좋은 아침이에요.\n\n<notice>회의 1건</notice>\n<resume-done id=\"a1\"/>");
        NoticeSummary ask = NoticeSummary.split("고를 게 있어요.\n\n<notice>공고 2건</notice>\n\n<ask>\n<question header=\"고르기\">어느 쪽?</question>\n</ask>");

        assertThat(done).isEqualTo(new NoticeSummary("좋은 아침이에요.\n\n<resume-done id=\"a1\"/>", "회의 1건"));
        assertThat(ask.summary()).isEqualTo("공고 2건");
        assertThat(ask.text()).isEqualTo("고를 게 있어요.\n\n<ask>\n<question header=\"고르기\">어느 쪽?</question>\n</ask>");
    }


    @Test
    @DisplayName("코드 블록 안의 표지는 예시로 보고 답을 그대로 두며 요약이 없다")
    void keepsMarkerInCodeBlock() {
        String answer = "이렇게 써요.\n```\n<notice>예시</notice>\n```";

        assertThat(NoticeSummary.split(answer)).isEqualTo(new NoticeSummary(answer, null));
    }


    @Test
    @DisplayName("흘리는 동안에도 코드 블록 안의 표지 예시는 빼거나 보류하지 않고, 블록 밖의 표지 줄만 뺀다")
    void streamKeepsMarkerInCodeBlock() {
        String example = "이렇게 써요.\n```\n<notice>예시</notice>\n";

        assertThat(NoticeSummary.visibleWhileStreaming(example)).isEqualTo(example);
        assertThat(NoticeSummary.visibleWhileStreaming("이렇게 써요.\n```\n<noti")).isEqualTo("이렇게 써요.\n```\n<noti");
        assertThat(NoticeSummary.visibleWhileStreaming(example + "```\n<notice>요약</notice>\n끝")).isEqualTo(example + "```\n끝");
    }


    @Test
    @DisplayName("표지만 있는 답은 빈 답과 요약이 되고, 빈 표지는 요약이 없다")
    void markerOnlyAndBlankMarker() {
        assertThat(NoticeSummary.split("<notice>회의 2건</notice>")).isEqualTo(new NoticeSummary("", "회의 2건"));
        assertThat(NoticeSummary.split("답\n<notice>  </notice>")).isEqualTo(new NoticeSummary("답", null));
    }


    @Test
    @DisplayName("요약 안의 연속 공백은 하나로 접고, 80자를 넘으면 79자와 말줄임표로 자르며 이모지를 반으로 자르지 않는다")
    void shortensLongSummary() {
        String summary = NoticeSummary.split("답\n<notice>" + "가".repeat(100) + "</notice>").summary();

        assertThat(summary).hasSize(NoticeSummary.MAX_LENGTH).endsWith("…");
        assertThat(NoticeSummary.split("답\n<notice>회의\t2건   메일 1건</notice>").summary()).isEqualTo("회의 2건 메일 1건");
        String emoji = NoticeSummary.split("답\n<notice>" + "가".repeat(78) + "📅📅📅</notice>").summary();
        assertThat(emoji.codePointCount(0, emoji.length())).as("이모지를 반으로 자르지 않는다").isEqualTo(NoticeSummary.MAX_LENGTH);
        assertThat(emoji).endsWith("📅…");
    }


    @Test
    @DisplayName("null 이나 빈 답, [SILENT] 만 있는 답은 요약 없이 그대로다")
    void leavesEmptyAndSilent() {
        assertThat(NoticeSummary.split(null)).isEqualTo(new NoticeSummary("", null));
        assertThat(NoticeSummary.split("[SILENT]")).isEqualTo(new NoticeSummary("[SILENT]", null));
    }
}
