package com.bifos.assistant.proactive.check.suggest.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서 제안 입력 글의 구역을 본다. 값은 합성이다. */
class TaskSuggestInputTest {

    @Test
    @DisplayName("끝난 일이 줄 상한을 넘으면 넣은 줄 뒤에 일부 읽지 못함을 적어 모두 준 것처럼 보이지 않게 한다")
    void marksCutTitles() {
        List<String> titles = IntStream.rangeClosed(1, TaskSuggestResults.TITLES_MAX + 1).mapToObj(number -> "끝난 일 " + number + "번").toList();

        assertThat(input(titles)).contains("- 끝난 일 " + TaskSuggestResults.TITLES_MAX + "번\n</external-data>\n일부 읽지 못함")
            .doesNotContain("끝난 일 " + (TaskSuggestResults.TITLES_MAX + 1) + "번");
        assertThat(input(titles.subList(0, TaskSuggestResults.TITLES_MAX))).doesNotContain("일부 읽지 못함");
    }


    @Test
    @DisplayName("기본 비서에 붙은 서비스가 있으면 입력에 직접 읽을 서비스를 넣고, 없으면 그 구역이 없다")
    void listsServicesToReadDirectly() {
        Instant now = Instant.parse("2026-12-24T00:00:00Z");
        SuggestContext withMail = new SuggestContext(null, SuggestContext.Entrusted.NONE, SuggestContext.Facts.none(), List.of(), true, List.of(),
            SuggestContext.Facts.none(), SuggestContext.Repeats.NONE, List.of("검사용 메일"));

        assertThat(TaskSuggestInput.of("시작", withMail, now, ZoneOffset.UTC, "UTC")).contains("직접 읽을 서비스\n- 검사용 메일");
        assertThat(TaskSuggestInput.of("시작", SuggestContext.EMPTY, now, ZoneOffset.UTC, "UTC")).doesNotContain("직접 읽을 서비스");
    }


    private static String input(List<String> finished) {
        SuggestContext context = new SuggestContext(null, SuggestContext.Entrusted.NONE, SuggestContext.Facts.of(finished), List.of(), true,
            List.of(), SuggestContext.Facts.none(), SuggestContext.Repeats.NONE, List.of());
        return TaskSuggestInput.of("시작", context, Instant.parse("2026-11-02T00:00:00Z"), ZoneId.of("Asia/Seoul"), "Asia/Seoul");
    }
}
