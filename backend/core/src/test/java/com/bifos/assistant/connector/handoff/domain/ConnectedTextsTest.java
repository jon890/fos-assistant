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
        when(action.paymentRootId()).thenReturn(null);
        when(action.handoff()).thenReturn(ActionHandoff.open(need, null, Instant.parse("2026-12-03T00:00:00Z")));
        return action;
    }


    @Test
    @DisplayName("일을 하다 뜬 로그인 카드는 사용자가 쓴 글을 읽지 않고 마침 글만 준다. 읽기가 실패해도 카드를 닫을 수 있다")
    void loginCardDoesNotReadRequests() {
        String text = ConnectedTexts.resume(card(HandoffNeed.LOGIN), "네이버", () -> {
            throw new IllegalStateException("읽지 않아야 한다");
        });

        assertThat(text).isEqualTo(HandoffNeed.LOGIN.doneFor("네이버", false));
    }


    @Test
    @DisplayName("마지막 단추 카드를 마치면 그 카드가 닫혔다고 알리고, 결제 묶음에 든 주문서면 새 카드를 띄우라고 적지 않는다")
    void lastButtonCardTellsItIsClosed() {
        ConnectorAction post = card(HandoffNeed.HUMAN_STEP);
        ConnectorAction order = card(HandoffNeed.HUMAN_STEP);
        when(order.paymentRootId()).thenReturn(7L);

        assertThat(ConnectedTexts.resume(post, "예시 게시판", List::of)).contains("이 카드는 닫혔어요", "새 카드를 띄워").endsWith("다른 일은 그대로 두세요.");
        assertThat(ConnectedTexts.resume(order, "예시 쇼핑", List::of)).isEqualTo("[예시 쇼핑] 마지막 단추를 직접 눌렀어요. 그다음부터 이어서 해 주세요. 다른 일은 그대로 두세요.");
    }


    @Test
    @DisplayName("연결 카드는 사용자가 쓴 글을 보낸 순서로 붙인다")
    void connectionCardListsRequests() {
        assertThat(ConnectedTexts.resume(card(HandoffNeed.CONNECTION), "Gmail", () -> List.of("메일 연결해 줘", "청구서 찾아 줘")))
            .endsWith("1. 메일 연결해 줘\n2. 청구서 찾아 줘");
    }
}
