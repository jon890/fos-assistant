package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과를 전하는 답의 지시가 딸린 기록 문서를 다루는 법이다(docs/features/proactive/linked-change/design.md 의 「결과 답의 지시」). */
class TurnIntentLinkedRecordsTest {

    @Test
    @DisplayName("결과를 전하는 답은 다른 기억은 고치지 않고 묻되, 비서가 남긴 딸린 기록 문서는 결과대로 고치게 한다")
    void updatesLinkedRecordFromResults() {
        assertThat(TurnIntent.RESULT_HANDLING_RULES).containsSubsequence("기억을 고치지 말고, 바꿀 것이 있으면 사용자에게 묻는다", "딸린 기록 문서는 결과대로 고친다");
    }
}
