package com.bifos.assistant.connector.handoff.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import java.time.Clock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConversationBrowserRefusalsTest {

    @Test
    @DisplayName("같은 실행의 같은 차단 까닭은 한 번만 저장하고, 스위치 꺼짐, 관리자 끔, 동시 수 초과마다 정해 둔 안내 줄을 남긴다")
    void storesOncePerExecutionAndReason() {
        ConversationNotices notices = mock(ConversationNotices.class);
        var refusals = new ConversationBrowserRefusals(notices, Clock.systemUTC());

        refusals.post(1L, 9L, Reason.USER_OFF);
        refusals.post(1L, 9L, Reason.USER_OFF);
        refusals.post(1L, 9L, Reason.ADMIN_OFF);
        refusals.post(2L, 9L, Reason.USER_OFF);
        refusals.post(1L, 9L, Reason.BROWSER_CAPACITY);
        refusals.post(1L, 9L, Reason.BROWSER_CAPACITY);

        verify(notices, times(2)).save(9L, "비서가 내 브라우저를 쓰지 않게 꺼 두셨어요. [브라우저 설정](/connections#browser)");
        verify(notices).save(9L, "관리자가 비서의 브라우저 사용을 꺼 두었어요");
        // 동시 수가 차서 켜지 못한 때도 한 실행에 한 번 안내한다(서비스 연결 스펙 REQ6).
        verify(notices).save(9L, "브라우저를 켤 수 없어요. 잠시 뒤 다시 부탁해 주세요");
    }
}
