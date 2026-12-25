package com.bifos.assistant.proactive.check.suggest.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서 제안 로그 줄의 읽은 기록 꼴(docs/features/agent/task-catalog/design.md 의 「근거를 보이는 제안(PR5, PR6)」 의 로그)을 본다. 값은 합성이다. */
class TaskSuggestResultsTest {

    @Test
    @DisplayName("로그에는 카드 순번과 번호 꼴의 읽은 기록만 찍고, 글이 든 원소는 개수만 찍는다")
    void logsOnlyNumberedReads() {
        List<SuggestedCard> kept = List.of(
            card(List.of("execution:41", "memory:7")),
            card(List.of("memory:9", "지난주 주문 목록", "call_abc")),
            card(List.of()));

        assertThat(TaskSuggestResults.reads(kept)).isEqualTo("0:[execution:41,memory:7];1:[memory:9,+2];2:[]");
        assertThat(TaskSuggestResults.ids(List.of("execution:42", "로그인 필요한 쇼핑"))).isEqualTo("[execution:42,+1]");
        assertThat(TaskSuggestResults.ids(List.of())).isEqualTo("[]");
    }


    @Test
    @DisplayName("번호 꼴과 비슷해도 대소문자나 뒤에 글이 붙으면 번호로 찍지 않는다")
    void rejectsLookalikeIds() {
        assertThat(TaskSuggestResults.ids(List.of("Execution:41", "memory:7 메모", "memory:", "execution:12a"))).isEqualTo("[+4]");
    }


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

        assertThat(TaskSuggestResults.input(withMail, now, ZoneOffset.UTC, "UTC")).contains("직접 읽을 서비스\n- 검사용 메일");
        assertThat(TaskSuggestResults.input(SuggestContext.EMPTY, now, ZoneOffset.UTC, "UTC")).doesNotContain("직접 읽을 서비스");
    }


    private static String input(List<String> finished) {
        SuggestContext context = new SuggestContext(null, SuggestContext.Entrusted.NONE, SuggestContext.Facts.of(finished), List.of(), true,
            List.of(), SuggestContext.Facts.none(), SuggestContext.Repeats.NONE, List.of());
        return TaskSuggestResults.input(context, Instant.parse("2026-11-02T00:00:00Z"), ZoneId.of("Asia/Seoul"), "Asia/Seoul");
    }


    private static SuggestedCard card(List<String> readIds) {
        return new SuggestedCard("0".repeat(32), "제목", "설명", "근거", "까닭", "할 일", "목표", List.of("하나", "둘"), "life", "knowledge:a",
            readIds, "읽은 곳", List.of());
    }
}
