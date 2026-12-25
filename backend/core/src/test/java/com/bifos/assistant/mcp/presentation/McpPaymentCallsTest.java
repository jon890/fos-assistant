package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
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
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
    @DisplayName("옵션 칸을 뺀 줄과 null 인 줄은 보이지 않은 옵션으로 같게 받고, 빈 배열은 옵션 없음으로 구분한다")
    void hiddenOptionsAreNull() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, mock(SyntheticBrowser.class));
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        var orders = request.putArray("orders");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차").putNull("options");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차").putArray("options");
        when(tools.report(isNull(), isNull(), eq(true), anyList())).thenReturn(Map.of("isError", false));

        assertThat(calls.report(null, json.valueToTree(1), request)).doesNotContainKey("error");

        ArgumentCaptor<List<PaymentHandoffs.Line>> lines = ArgumentCaptor.captor();
        verify(tools).report(isNull(), isNull(), eq(true), lines.capture());
        assertThat(lines.getValue()).extracting(PaymentHandoffs.Line::options).containsExactly(null, null, List.of());
    }


    @Test
    @DisplayName("주문서 요약에서 빠졌거나 null 인 옵션은 보이지 않은 것으로 두고, 빈 배열은 옵션 없음으로 구분한다")
    void hiddenSheetOptionsAreNull() {
        var json = JsonMapper.builder().build();
        var missing = json.createObjectNode().put("product", "구름 보리차");
        var empty = json.createObjectNode().put("product", "구름 보리차");
        empty.putArray("options");

        assertThat(McpPaymentCalls.orderOf(missing).orElseThrow().orElseThrow().options()).isNull();
        assertThat(McpPaymentCalls.orderOf(missing.deepCopy().putNull("options")).orElseThrow().orElseThrow().options()).isNull();
        assertThat(McpPaymentCalls.orderOf(empty).orElseThrow().orElseThrow().options()).isEmpty();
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
