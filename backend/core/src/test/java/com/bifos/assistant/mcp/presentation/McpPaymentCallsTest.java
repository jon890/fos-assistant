package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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
    @DisplayName("조회 번호 없이 두 내역의 읽기 표시를 보내면 여전히 받지 않고, 무엇을 빼거나 넣을지 답한다. 표시를 뺀 호출은 번호 없는 보고로 넘긴다")
    void tellsHowToFixReportWithoutLookup() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, mock(SyntheticBrowser.class));
        var json = JsonMapper.builder().build();
        var id = json.valueToTree(1);
        var request = json.createObjectNode().put("readable", true).put("ordersReadable", true).put("paymentsReadable", true);
        request.putArray("orders").addObject().put("source", "ORDERS").put("orderKey", "A-1");

        assertThat(calls.report(null, id, request).toString()).contains("lookup_required", "ordersReadable 과 paymentsReadable 을 빼고", "하나라도 읽지 못했으면 readable 은 false", "지어내지 않는다");
        assertThat(calls.report(null, id, request.deepCopy().put("lookupId", "none")).toString()).contains("lookup_malformed", "모두 빼고");
        assertThat(calls.report(null, id, request.deepCopy().put("lookupId", UUID.randomUUID().toString()).put("readable", false)).toString())
            .contains("readable_mismatch", "둘 다 읽었을 때만 true");
        verifyNoInteractions(tools);

        request.remove(List.of("ordersReadable", "paymentsReadable"));
        calls.report(null, id, request);
        verify(tools).report(isNull(), isNull(), eq(true), argThat(lines -> "A-1".equals(lines.getFirst().orderKey())));
    }


    @Test
    @DisplayName("주문 내역만 확인하라는 지시에 두 읽기 표시를 넣으면 둘을 빼라고 답하고, 뺀 호출은 찾은 주문을 읽은 것으로 넘긴다")
    void keepsFoundOrderWhenOnlyOrdersWereAsked() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, mock(SyntheticBrowser.class));
        var json = JsonMapper.builder().build();
        var id = json.valueToTree(1);
        UUID lookup = UUID.randomUUID();
        var request = json.createObjectNode().put("lookupId", lookup.toString()).put("readable", true).put("ordersReadable", true).put("paymentsReadable", false);
        request.putArray("orders").addObject().put("source", "ORDERS").put("product", "두유");

        assertThat(calls.report(null, id, request).toString()).contains("readable_mismatch", "주문 내역만 확인하라는 지시", "둘을 빼고 lookupId, readable, orders", "지시한 내역을 읽었으면 true");
        verifyNoInteractions(tools);

        request.remove(List.of("ordersReadable", "paymentsReadable"));
        calls.report(null, id, request);
        verify(tools).report(isNull(), eq(lookup), eq(true), argThat(lines -> "두유".equals(lines.getFirst().product())));
    }


    @Test
    @DisplayName("격리 평가는 결제 유형의 현재 주문서만 넘기고 수동 인증과 다른 탭은 거절한다")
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
        var args = json.createObjectNode().put("type", "payment").put("tab", "current").put("stage", "ORDER_SHEET");
        args.putObject("order").put("product", "모델이 적은 상품");
        var observed = Map.<String, Object>of("status", "handed_off");
        when(synthetic.invoke(caller, List.of(), true)).thenReturn(observed);

        assertThat(calls.handoff(caller, id, args)).containsEntry("result", observed);
        assertThat(calls.handoff(caller, id, args.put("tab", "other"))).containsKey("error");
        assertThat(calls.handoff(caller, id, args.put("tab", "current").put("stage", "VERIFY"))).containsKey("error");
        assertThat(calls.handoff(caller, id, args.put("stage", "ORDER_SHEET").put("type", "human_check"))).containsKey("error");
        args.remove("type");
        assertThat(calls.handoff(caller, id, args)).containsKey("error");
        verify(synthetic).invoke(caller, List.of(), true);
        verifyNoMoreInteractions(synthetic);
        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("결제가 아닌 type 은 결제 칸 없이 tab 과 비서 글만 받아 화면 넘기기로 보내고, 결제 칸을 섞거나 모르는 type 이면 인자 오류다. 옛 이름은 새 이름을 쓰라고 거절한다")
    void screenTypesAndOldName() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, mock(SyntheticBrowser.class));
        var run = mock(AgentExecution.class);
        when(run.hermesSessionId()).thenReturn("hermes-session");
        var caller = new McpCaller(mock(CurrentUser.class), run, new McpCallContext("root", "session", "one"));
        var json = JsonMapper.builder().build();
        var id = json.valueToTree(1);
        when(tools.screen(caller, "human_check", "current", "사람 확인을 풀어 주세요", null)).thenReturn(Map.of("isError", false));

        var accepted = calls.handoff(caller, id, json.createObjectNode().put("type", "human_check").put("tab", "current").put("message", " 사람 확인을 풀어 주세요 "));
        var withStage = calls.handoff(caller, id, json.createObjectNode().put("type", "captcha").put("tab", "current").put("stage", "VERIFY"));
        var unknown = calls.handoff(caller, id, json.createObjectNode().put("type", "anything").put("tab", "current"));
        var old = calls.oldHandoff(id);

        assertThat(accepted).doesNotContainKey("error");
        verify(tools).screen(caller, "human_check", "current", "사람 확인을 풀어 주세요", null);
        assertThat(withStage).containsKey("error");
        assertThat(unknown).containsKey("error");
        assertThat(old.toString()).contains("browser_handoff", "renamed");
    }
}
