package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 판정이 막은 호출만 그 실행의 작업 과정에 줄로 넣는지 본다. */
class BlockedToolLinesTest {
    private static final String TOOL = "mcp_naver_shopping_prepare_checkout";

    private final SessionOwnerResolver owners = mock(SessionOwnerResolver.class);
    private final LiveRunEvents liveEvents = mock(LiveRunEvents.class);
    private final BlockedToolLines lines = new BlockedToolLines(owners, liveEvents);


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(11L);
        when(owners.resolve("dad", "root", "session")).thenReturn(origin);
    }


    @Test
    @DisplayName("연결 상태로 막은 답은 그 실행에 연결 상태 요약을 붙인 막힌 줄을 넣는다")
    void showsConnectionBlockWithNote() {
        lines.show("dad", "root", "session", "call-1", TOOL, "{}",
            ConnectorPolicyAnswer.blocked("막음", ConnectorPolicyAnswer.CONNECTION_NOTE));

        verify(liveEvents).showBlocked(eq(11L), eq("call-1"), eq(TOOL), eq(ConnectorPolicyAnswer.CONNECTION_NOTE), anyString());
    }


    @Test
    @DisplayName("까닭 요약이 없는 거절은 어느 검사인지 적지 않은 요약으로 넣는다")
    void hidesSecurityReason() {
        lines.show("dad", "root", "session", "call-1", TOOL, "{}", new ConnectorPolicyAnswer(false, "막음", null));

        verify(liveEvents).showBlocked(eq(11L), eq("call-1"), eq(TOOL), eq(BlockedToolLines.HIDDEN_NOTE), anyString());
    }


    @Test
    @DisplayName("허용과 승인 요청, 같은 주문의 승인 카드가 이미 떠 있다는 답은 줄을 넣지 않는다")
    void skipsAllowedAndApprovalAnswers() {
        lines.show("dad", "root", "session", "call-1", TOOL, "{}", ConnectorPolicyAnswer.allowedBy(1L));
        lines.show("dad", "root", "session", "call-2", TOOL, "{}", new ConnectorPolicyAnswer(false, "승인 필요", UUID.randomUUID()));
        lines.show("dad", "root", "session", "call-3", TOOL, "{}",
            new ConnectorPolicyAnswer(false, ConnectorApprovalReply.PENDING_MARKER + " 같은 주문", null));

        verify(liveEvents, never()).showBlocked(any(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("실행을 찾지 못한 호출은 붙일 곳이 없어 줄을 넣지 않고 예외를 던지지 않는다")
    void skipsWhenOriginIsUnknown() {
        when(owners.resolve("dad", "root", "other")).thenThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "x"));

        lines.show("dad", "root", "other", "call-1", TOOL, "{}", new ConnectorPolicyAnswer(false, "막음", null));

        verify(liveEvents, never()).showBlocked(any(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("같은 호출 번호라도 도구나 인자가 다르면 다른 호출로 나누고, 같은 호출의 판정이 다시 오면 같은 값으로 넘긴다")
    void separatesReusedCallIds() {
        lines.show("dad", "root", "session", "call-1", TOOL, "{\"a\":1}", new ConnectorPolicyAnswer(false, "막음", null));
        lines.show("dad", "root", "session", "call-1", TOOL, "{\"a\":2}", new ConnectorPolicyAnswer(false, "막음", null));
        lines.show("dad", "root", "session", "call-1", TOOL, "{\"a\":1}", new ConnectorPolicyAnswer(false, "막음", null));

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(liveEvents, times(3)).showBlocked(eq(11L), eq("call-1"), eq(TOOL), any(), keys.capture());
        assertThat(keys.getAllValues().get(0)).isNotEqualTo(keys.getAllValues().get(1)).isEqualTo(keys.getAllValues().get(2));
    }
}
