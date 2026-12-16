package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SyntheticBrowser;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class McpPaymentCallsTest {
    @Test
    @DisplayName("두 내역 중 한쪽의 읽기 표시가 빠지거나 전체 표시와 모순되면 보고를 넘기지 않는다")
    void validatesReadSources() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, mock(SyntheticBrowser.class));
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("lookupId", UUID.randomUUID().toString()).put("readable", true).put("ordersReadable", true);
        request.putArray("orders");
        calls.report(null, json.valueToTree(1), request);
        calls.report(null, json.valueToTree(2), request.put("paymentsReadable", false));
        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("합성 평가는 현재 격리 탭의 주문서나 인증만 넘기고 실제 결제 도구를 호출하지 않는다")
    void isolatesCurrentOrderHandoff() {
        var tools = mock(McpPaymentTools.class);
        var synthetic = mock(SyntheticBrowser.class);
        var calls = new McpPaymentCalls(tools, synthetic);
        var run = mock(AgentExecution.class);
        String root = RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID()));
        when(run.hermesSessionId()).thenReturn(root);
        var caller = new McpCaller(mock(CurrentUser.class), run, new McpCallContext(root, root, "one"));
        var json = JsonMapper.builder().build();
        var id = json.valueToTree(1);
        var args = json.createObjectNode().put("tab", "current").put("stage", "ORDER_SHEET");
        args.putObject("order").put("product", "모델이 적은 상품");
        var observed = Map.<String, Object>of("status", "handed_off");
        when(synthetic.invoke(caller, List.of(), true)).thenReturn(observed);
        when(synthetic.verify(caller)).thenReturn(observed);

        assertThat(calls.handoff(caller, id, args)).containsEntry("result", observed);
        assertThat(calls.handoff(caller, id, args.put("tab", "other"))).containsKey("error");
        assertThat(calls.handoff(caller, id, args.put("tab", "current").put("stage", "VERIFY"))).containsEntry("result", observed);
        verify(synthetic).invoke(caller, List.of(), true);
        verify(synthetic).verify(caller);
        verifyNoMoreInteractions(synthetic);
        verifyNoInteractions(tools);
    }
}
