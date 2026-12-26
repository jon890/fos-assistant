package com.bifos.assistant.proactive.check.suggest.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서 제안 로그 줄의 읽은 기록 꼴(docs/features/agent/task-catalog/design.md 의 「근거를 보이는 제안(PR5, PR6)」 의 로그)을 본다. 값은 합성이다. */
class TaskSuggestReceiverTest {

    @Test
    @DisplayName("로그에는 카드 순번과 번호 꼴의 읽은 기록만 찍고, 글이 든 원소는 개수만 찍는다")
    void logsOnlyNumberedReads() {
        List<SuggestedCard> kept = List.of(
            card(List.of("execution:41", "memory:7")),
            card(List.of("memory:9", "지난주 주문 목록", "call_abc")),
            card(List.of()));

        assertThat(TaskSuggestReceiver.reads(kept)).isEqualTo("0:[execution:41,memory:7];1:[memory:9,+2];2:[]");
        assertThat(TaskSuggestReceiver.ids(List.of("execution:42", "로그인 필요한 쇼핑"))).isEqualTo("[execution:42,+1]");
        assertThat(TaskSuggestReceiver.ids(List.of())).isEqualTo("[]");
    }


    @Test
    @DisplayName("번호 꼴과 비슷해도 대소문자나 뒤에 글이 붙으면 번호로 찍지 않는다")
    void rejectsLookalikeIds() {
        assertThat(TaskSuggestReceiver.ids(List.of("Execution:41", "memory:7 메모", "memory:", "execution:12a"))).isEqualTo("[+4]");
    }


    private static SuggestedCard card(List<String> readIds) {
        return new SuggestedCard("0".repeat(32), "제목", "설명", "근거", "까닭", "할 일", "목표", List.of("하나", "둘"), "life", "knowledge:a",
            readIds, "읽은 곳", List.of());
    }
}
