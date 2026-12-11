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
    @DisplayName("표지가 맨 끝 줄이 아니면 예시로 보고 답을 그대로 두며 요약이 없다")
    void keepsMarkerInMiddle() {
        String answer = "<notice>예시</notice>\n이렇게 쓰면 돼요.";

        NoticeSummary split = NoticeSummary.split(answer);

        assertThat(split.text()).isEqualTo(answer);
        assertThat(split.summary()).isNull();
    }


    @Test
    @DisplayName("표지만 있는 답은 빈 답과 요약이 되고, 빈 표지는 요약이 없다")
    void markerOnlyAndBlankMarker() {
        assertThat(NoticeSummary.split("<notice>회의 2건</notice>")).isEqualTo(new NoticeSummary("", "회의 2건"));
        assertThat(NoticeSummary.split("답\n<notice>  </notice>")).isEqualTo(new NoticeSummary("답", null));
    }


    @Test
    @DisplayName("요약 안의 연속 공백은 하나로 접고, 80자를 넘으면 79자와 말줄임표로 자른다")
    void shortensLongSummary() {
        String summary = NoticeSummary.split("답\n<notice>" + "가".repeat(100) + "</notice>").summary();

        assertThat(summary).hasSize(NoticeSummary.MAX_LENGTH).endsWith("…");
        assertThat(NoticeSummary.split("답\n<notice>회의\t2건   메일 1건</notice>").summary()).isEqualTo("회의 2건 메일 1건");
    }


    @Test
    @DisplayName("null 이나 빈 답, [SILENT] 만 있는 답은 요약 없이 그대로다")
    void leavesEmptyAndSilent() {
        assertThat(NoticeSummary.split(null)).isEqualTo(new NoticeSummary("", null));
        assertThat(NoticeSummary.split("[SILENT]")).isEqualTo(new NoticeSummary("[SILENT]", null));
    }
}
