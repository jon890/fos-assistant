package com.bifos.assistant.connector.handoff.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 카드를 마친 뒤 비서에게 주는 글이다. */
class ConnectedTextsTest {

    private static ConnectorAction card(HandoffNeed need) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.handoff()).thenReturn(ActionHandoff.open(need, null, Instant.parse("2026-12-03T00:00:00Z")));
        return action;
    }


    @Test
    @DisplayName("일을 하다 뜬 로그인 카드는 사용자가 쓴 글을 읽지 않고 마침 글만 준다. 읽기가 실패해도 카드를 닫을 수 있다")
    void loginCardDoesNotReadRequests() {
        String text = ConnectedTexts.resume(card(HandoffNeed.LOGIN), "네이버", () -> {
            throw new IllegalStateException("읽지 않아야 한다");
        });

        assertThat(text).isEqualTo(HandoffNeed.LOGIN.doneFor("네이버"));
    }


    @Test
    @DisplayName("연결 카드는 사용자가 쓴 글을 보낸 순서로 붙인다")
    void connectionCardListsRequests() {
        assertThat(ConnectedTexts.resume(card(HandoffNeed.CONNECTION), "Gmail", () -> List.of("메일 연결해 줘", "청구서 찾아 줘")))
            .endsWith("1. 메일 연결해 줘\n2. 청구서 찾아 줘");
    }
}
