package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과를 전하는 답의 지시가 딸린 기록 문서를 다루는 법이다(docs/features/proactive/linked-change/design.md 의 「결과 답의 지시」). */
class TurnIntentLinkedRecordsTest {

    @Test
    @DisplayName("결과를 전하는 답은 기억을 고치지 않는 규칙에서 딸린 기록 문서만 빼고 딸린 기록 맞추기 절을 따르게 한다")
    void excludesLinkedRecordFromMemoryRule() {
        assertThat(TurnIntent.RESULT_HANDLING_RULES).containsSubsequence("기억을 고치지 말고, 바꿀 것이 있으면 사용자에게 묻는다",
            "제목이 「딸린 기록:」 으로 시작하는 문서는 이 규칙에서 빼고, 딸린 기록 맞추기 절이 있으면 그 절을 따른다");
    }


    @Test
    @DisplayName("결과를 다시 전하는 답은 딸린 기록 문서와 카드는 다루되 지출과 일정은 쓰지 않고 읽어 확인한 것만 알리게 한다")
    void retryReadsButNeverWritesRecords() {
        assertThat(TurnIntent.DELIVERY_RETRY_INSTRUCTION).containsSubsequence("딸린 기록 맞추기 절이 있으면 딸린 기록을 읽고, 딸린 기록 문서를 고치고, 그 절의 카드를 둘 수 있다",
            "지출과 일정은 이때도 넣거나 고치거나 지우지 않는다", "읽어서 확인한 것만 알린다");
    }
}
