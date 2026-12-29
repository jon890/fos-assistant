package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.time.ZoneId;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import java.util.function.Supplier;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class McpPaymentCallsTest {
    private static final ServiceTimeProperties SEOUL = new ServiceTimeProperties("Asia/Seoul");


    @ParameterizedTest
    @CsvSource({"2026-12-26 04:23,2026-12-25T19:23:00Z,false", "2026-12-26T04:23,2026-12-25T19:23:00Z,false", "2026-12-26 04:23:11,2026-12-25T19:23:11Z,false",
        "2026-12-26T04:23:11Z,2026-12-26T04:23:11Z,true", "2026-12-26T04:23:11+09:00,2026-12-25T19:23:11Z,true", "2026-12-26 04:23-05:00,2026-12-26T09:23:00Z,true"})
    @DisplayName("화면에 시간대가 적혀 있었으면 붙인 시간대를 그대로 쓰고, 붙이지 않았으면 서비스 시간대로 읽는다")
    void readsShownZone(String seen, Instant expected, boolean zoned) {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        request.putArray("orders").addObject().put("source", "ORDERS").put("orderedAt", seen).put("timeZoneShown", true);

        new McpPaymentCalls(tools, SEOUL).report(null, request);

        verify(tools).report(isNull(), isNull(), argThat(read -> expected.equals(read.orders().getFirst().orderedAt()) && read.orders().getFirst().orderedOn() == null
            && read.orders().getFirst().timeZoneShown() == zoned));
    }


    @ParameterizedTest
    @CsvSource({"2026-12-26T04:23:11Z,2026-12-25T19:23:11Z", "2026-12-26 04:23-05:00,2026-12-25T19:23:00Z"})
    @DisplayName("화면에 시간대 표시가 없었으면 비서가 붙인 시간대를 쓰지 않고 화면에 적힌 시각을 서비스 시간대로 읽는다")
    void ignoresGuessedZone(String seen, Instant expected) {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        var orders = request.putArray("orders");
        orders.addObject().put("source", "ORDERS").put("orderedAt", seen);
        orders.addObject().put("source", "ORDERS").put("orderedAt", seen).put("timeZoneShown", false);
        orders.addObject().put("source", "ORDERS").put("orderedAt", seen).putNull("timeZoneShown");

        new McpPaymentCalls(tools, SEOUL).report(null, request);

        verify(tools).report(isNull(), isNull(), argThat(read -> read.orders().size() == 3
            && read.orders().stream().allMatch(line -> expected.equals(line.orderedAt()) && !line.timeZoneShown())));
    }


    @Test
    @DisplayName("줄이 없는 내역의 근거를 그대로 넘기고, 비운 글은 적지 않은 것으로 본다. 모르는 칸이나 출처가 있으면 받지 않는다")
    void readsEmptyHistories() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        request.putArray("orders");
        var empties = request.putArray("emptyHistories");
        empties.addObject().put("source", "ORDERS").put("seenText", "주문 내역이 없습니다").put("viewedRange", "최근 3개월, 전체").put("site", "example.com");
        empties.addObject().put("source", "PAYMENTS").put("seenText", " ").put("viewedRange", "모름");

        calls.report(null, request);

        var expected = List.of(new PaymentHandoffs.EmptyHistory("ORDERS", "주문 내역이 없습니다", "최근 3개월, 전체", "example.com"), new PaymentHandoffs.EmptyHistory("PAYMENTS", null, "모름"));
        verify(tools).report(isNull(), isNull(), argThat(read -> read.orders().isEmpty() && read.emptyHistories().equals(expected)));
        for (var wrong : List.of(json.createObjectNode().put("source", "CART").put("seenText", "없음").put("viewedRange", "전체"),
            json.createObjectNode().put("source", "ORDERS").put("note", "없음"), json.createObjectNode().put("seenText", "없음"))) {
            var broken = json.createObjectNode().put("readable", true);
            broken.putArray("orders");
            broken.putArray("emptyHistories").add(wrong);
            assertThat(rejected(() -> calls.report(null, broken))).as(wrong.toString()).startsWith("invalid_arguments");
        }
        verifyNoMoreInteractions(tools);
    }


    @ParameterizedTest(name = "주문 내역 읽음={0}, 결제 내역 읽음={1}, 줄이 있는 내역={2}, 근거를 적은 내역={3}")
    @CsvSource({",,,,false", ",,,ORDERS,true", ",,ORDERS,,true", "true,true,,ORDERS,false", "true,true,PAYMENTS,ORDERS,true", "true,true,PAYMENTS,,true", "true,true,ORDERS,,true", "true,false,PAYMENTS,,true", "true,false,,,false",
        "true,false,,ORDERS,true", "false,true,PAYMENTS,,true", "false,false,,,true"})
    @DisplayName("줄이 하나도 없는 보고에서 읽었다고 한 내역의 근거가 빠졌으면 넘기지 않고 근거를 채워 다시 보고하라고 답한다. 줄이 하나라도 있으면 그대로 넘겨 본 줄을 남기고, 읽지 못했다고 한 내역의 근거는 묻지 않는다")
    void asksForMissingGround(Boolean ordersRead, Boolean paymentsRead, String line, String ground, boolean accepted) {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", ordersRead == null || ordersRead && paymentsRead);
        if (ordersRead != null) {
            request.put("lookupId", UUID.randomUUID().toString()).put("ordersReadable", ordersRead).put("paymentsReadable", paymentsRead);
        }
        var orders = request.putArray("orders");
        if (line != null) {
            orders.addObject().put("source", line);
        }
        if (ground != null) {
            request.putArray("emptyHistories").addObject().put("source", ground).put("seenText", "내역이 없습니다").put("viewedRange", "전체 기간");
        }

        var calls = new McpPaymentCalls(tools, SEOUL);

        if (accepted) {
            calls.report(null, request);
            verify(tools).report(isNull(), any(), any());
        } else {
            assertThat(rejected(() -> calls.report(null, request))).contains("empty_ground_required", "나머지 칸은 그대로 다시 보고한다", "근거를 지어내지 않고");
            verifyNoInteractions(tools);
        }
    }


    @ParameterizedTest
    @CsvSource({"orderedAt,2026-12-26,orderedAt 에 날짜만 있고 시각이 없다", "orderedAt,어제 오후,orderedAt 을 날짜와 시각으로 읽을 수 없다",
        "orderedAt,2026-02-30 04:23,orderedAt 을 날짜와 시각으로 읽을 수 없다", "orderedOn,12월 26일,orderedOn 을 날짜로 읽을 수 없다"})
    @DisplayName("읽을 수 없는 주문 시각이나 날짜는 몇째 줄의 어느 칸이 왜 틀렸는지 말하고, 날짜만 있는 시각을 자정으로 지어내지 않는다")
    void tellsWhichOrderTimeIsMalformed(String field, String seen, String told) {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        var orders = request.putArray("orders");
        orders.addObject().put("source", "ORDERS").put("orderedOn", "2026-12-26");
        orders.addObject().put("source", "ORDERS").put(field, seen);

        assertThat(rejected(() -> new McpPaymentCalls(tools, SEOUL).report(null, request)))
            .contains("order_time_malformed", "2번째 줄", told, "날짜만 보이면 orderedAt 을 빼고 orderedOn 에", "timeZoneShown 을 true 로", "짐작해서 붙이지 않는다").doesNotContain("어제 오후", "12월 26일");
        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("시간대가 적힌 내역에 그 시간대를 붙이면 이번 결제로 읽고, 시각과 날짜를 모두 빼면 판정 모델이 없다고 해도 없음으로 받지 않는다")
    void readsForeignOrderAsThisPayment() {
        Instant sent = Instant.parse("2026-12-26T04:23:00Z");
        PaymentFlow flow = PaymentFlow.submitting(new PaymentFlow.Scope(null, 7L), new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 1, sent,
            "컵", "가게", List.of(), 1, 0, "카드", "집", 18900, 18900));

        PaymentOrderReport zoned = reported("2026-12-26 04:23Z");
        assertThat(zoned.orders().getFirst().orderedAt()).isEqualTo(sent);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), zoned, PaymentOrderMatch.Result.PAYMENT_FOUND, 1, 1, sent.plusSeconds(120), ZoneId.of("Asia/Seoul")))
            .isEqualTo(PaymentOrderMatch.Result.PAYMENT_FOUND);
        for (PaymentOrderReport report : List.of(zoned, reported(null))) {
            assertThat(PaymentOrderMatch.accepted(flow, List.of(), new PaymentOrderReport(true, report.orders(), true, true), PaymentOrderMatch.Result.NONE,
                null, null, sent.plusSeconds(120), ZoneId.of("Asia/Seoul"))).isEqualTo(PaymentOrderMatch.Result.AMBIGUOUS);
        }
    }


    /** 결제 내역만 읽은 보고를 도구 인자에서 판정이 받는 모양으로 바꾼다. */
    private static PaymentOrderReport reported(String seen) {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        var line = request.putArray("orders").addObject().put("source", "PAYMENTS").put("amountKrw", 18900).put("status", "CONFIRMED").put("amountKind", "CHARGE");
        if (seen != null) {
            line.put("orderedAt", seen).put("timeZoneShown", true);
        }
        var lines = new ArrayList<PaymentHandoffs.Line>();
        when(tools.report(isNull(), isNull(), any())).thenAnswer(call -> {
            lines.addAll(call.<PaymentHandoffs.Report>getArgument(2).orders());
            return Map.of();
        });
        new McpPaymentCalls(tools, SEOUL).report(null, request);
        var read = lines.getFirst();
        return new PaymentOrderReport(false, List.of(new PaymentOrderReport.Line("컵", read.amountKrw(), 1, read.orderedAt(), read.orderedOn(),
            PaymentOrderReport.Source.PAYMENTS, read.status(), null, null, read.amountKind())), false, true);
    }


    @Test
    @DisplayName("두 내역 중 한쪽의 읽기 표시가 빠지거나 전체 표시와 모순되면 보고를 넘기지 않는다")
    void validatesReadSources() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("lookupId", UUID.randomUUID().toString()).put("readable", true).put("ordersReadable", true);
        request.putArray("orders");
        assertThat(rejected(() -> calls.report(null, request))).startsWith("readable_mismatch");
        assertThat(rejected(() -> calls.report(null, request.put("paymentsReadable", false)))).startsWith("readable_mismatch");
        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("옵션 칸을 뺀 줄과 null 인 줄은 보이지 않은 옵션으로 같게 받고, 빈 배열은 옵션 없음으로 구분한다")
    void hiddenOptionsAreNull() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true);
        var orders = request.putArray("orders");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차").putNull("options");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차").put("site", "example.com").putArray("options");
        when(tools.report(isNull(), isNull(), any())).thenReturn(Map.of("isError", false));

        assertThat(calls.report(null, request)).isEqualTo(Map.of("isError", false));

        ArgumentCaptor<PaymentHandoffs.Report> read = ArgumentCaptor.captor();
        verify(tools).report(isNull(), isNull(), read.capture());
        assertThat(read.getValue().orders()).extracting(PaymentHandoffs.Line::options).containsExactly(null, null, List.of());
        assertThat(read.getValue().orders()).extracting(PaymentHandoffs.Line::site).as("읽은 사이트").containsExactly(null, null, "example.com");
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


    @ParameterizedTest
    @CsvSource({"SAME_PAYMENT,true", "OTHER_ORDER,false"})
    @DisplayName("내역의 주문이 방금 결제한 것인지 물은 데에 사용자가 답하면 내역 보고가 아니라 답으로 넘긴다")
    void passesUserAnswer(String answer, boolean samePayment) {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true).put("userAnswer", answer);
        request.putArray("orders");

        when(tools.answered(null, samePayment)).thenReturn(McpToolResult.text("답을 받았다"));

        var reply = new McpPaymentCalls(tools, SEOUL).report(null, request);

        verify(tools).answered(null, samePayment);
        assertThat(json.valueToTree(reply).at("/content/0/text").asString()).isEqualTo("답을 받았다");
        assertThat(json.valueToTree(reply).at("/isError").booleanValue()).isFalse();
    }


    @Test
    @DisplayName("사용자의 답에 모르는 값을 넣거나 주문 줄을 함께 보내면 받지 않는다")
    void refusesMixedUserAnswer() {
        var tools = mock(McpPaymentTools.class);
        var json = JsonMapper.builder().build();
        var unknown = json.createObjectNode().put("readable", true).put("userAnswer", "MAYBE");
        unknown.putArray("orders");
        var mixed = json.createObjectNode().put("readable", true).put("userAnswer", "OTHER_ORDER");
        mixed.putArray("orders").addObject().put("source", "ORDERS");

        assertThatThrownBy(() -> new McpPaymentCalls(tools, SEOUL).report(null, unknown)).isInstanceOf(McpArgumentsRejected.class);
        assertThatThrownBy(() -> new McpPaymentCalls(tools, SEOUL).report(null, mixed)).isInstanceOf(McpArgumentsRejected.class);

        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("조회 번호 없이 두 내역의 읽기 표시를 보내면 여전히 받지 않고, 무엇을 빼거나 넣을지 답한다. 표시를 뺀 호출은 번호 없는 보고로 넘긴다")
    void tellsHowToFixReportWithoutLookup() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var json = JsonMapper.builder().build();
        var request = json.createObjectNode().put("readable", true).put("ordersReadable", true).put("paymentsReadable", true);
        request.putArray("orders").addObject().put("source", "ORDERS").put("orderKey", "A-1");

        assertThat(rejected(() -> calls.report(null, request))).contains("lookup_required", "ordersReadable 과 paymentsReadable 만 빼고 나머지 칸은 그대로", "하나라도 읽지 못했으면 readable 은 false", "지어내지 않는다");
        assertThat(rejected(() -> calls.report(null, request.deepCopy().put("lookupId", "none")))).contains("lookup_malformed", "만 빼고 나머지 칸은 그대로");
        assertThat(rejected(() -> calls.report(null, request.deepCopy().put("lookupId", UUID.randomUUID().toString()).put("readable", false))))
            .contains("readable_mismatch", "둘 다 읽었을 때만 true");
        verifyNoInteractions(tools);

        request.remove(List.of("ordersReadable", "paymentsReadable"));
        calls.report(null, request);
        verify(tools).report(isNull(), isNull(), argThat(read -> read.readable() && "A-1".equals(read.orders().getFirst().orderKey())));
    }


    @Test
    @DisplayName("주문 내역만 확인하라는 지시에 두 읽기 표시를 넣으면 둘만 빼라고 답하고, 뺀 호출은 찾은 주문을 읽은 것으로 넘긴다")
    void keepsFoundOrderWhenOnlyOrdersWereAsked() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var json = JsonMapper.builder().build();
        UUID lookup = UUID.randomUUID();
        var request = json.createObjectNode().put("lookupId", lookup.toString()).put("readable", true).put("ordersReadable", true).put("paymentsReadable", false);
        request.putArray("orders").addObject().put("source", "ORDERS").put("product", "두유");

        assertThat(rejected(() -> calls.report(null, request))).contains("readable_mismatch", "주문 내역만 확인하라는 지시", "둘만 빼고 나머지 칸은 그대로", "지시한 내역을 읽었으면 true");
        verifyNoInteractions(tools);

        request.remove(List.of("ordersReadable", "paymentsReadable"));
        calls.report(null, request);
        verify(tools).report(isNull(), eq(lookup), argThat(read -> read.readable() && "두유".equals(read.orders().getFirst().product())));
    }


    @Test
    @DisplayName("격리 평가의 실행은 넘기기 도구를 받지 않아 주문서도 실제 실행처럼 화면 조작 도구로만 넘긴다")
    void refusesHandoffInSyntheticRun() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var run = mock(AgentExecution.class);
        String root = RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID()));
        when(run.hermesSessionId()).thenReturn(root);
        var caller = new McpCaller(mock(CurrentUser.class), run, new McpCallContext(root, root, "one"));
        var json = JsonMapper.builder().build();
        var args = json.createObjectNode().put("type", "payment").put("tab", "current").put("stage", "ORDER_SHEET");

        assertThat(rejected(() -> calls.handoff(caller, args))).startsWith("invalid_arguments");
        assertThat(rejected(() -> calls.handoff(caller, args.put("stage", "VERIFY")))).startsWith("invalid_arguments");
        args.remove("stage");
        assertThat(rejected(() -> calls.handoff(caller, args.put("type", "human_check")))).startsWith("invalid_arguments");
        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("결제가 아닌 type 은 결제 칸 없이 tab 과 비서 글만 받아 화면 넘기기로 보내고, 결제 칸을 섞거나 모르는 type 이면 인자 오류다. 옛 이름은 새 이름을 쓰라고 거절한다")
    void screenTypesAndOldName() {
        var tools = mock(McpPaymentTools.class);
        var calls = new McpPaymentCalls(tools, SEOUL);
        var run = mock(AgentExecution.class);
        when(run.hermesSessionId()).thenReturn("hermes-session");
        var caller = new McpCaller(mock(CurrentUser.class), run, new McpCallContext("root", "session", "one"));
        var json = JsonMapper.builder().build();
        when(tools.screen(caller, "human_check", "current", "사람 확인을 풀어 주세요", null)).thenReturn(Map.of("isError", false));

        var accepted = calls.handoff(caller, json.createObjectNode().put("type", "human_check").put("tab", "current").put("message", " 사람 확인을 풀어 주세요 "));
        var withStage = rejected(() -> calls.handoff(caller, json.createObjectNode().put("type", "captcha").put("tab", "current").put("stage", "VERIFY")));
        var unknown = rejected(() -> calls.handoff(caller, json.createObjectNode().put("type", "anything").put("tab", "current")));
        var old = calls.oldHandoff();

        assertThat(accepted).isEqualTo(Map.of("isError", false));
        verify(tools).screen(caller, "human_check", "current", "사람 확인을 풀어 주세요", null);
        assertThat(withStage).startsWith("invalid_arguments");
        assertThat(unknown).startsWith("invalid_arguments");
        assertThat(old.toString()).contains("browser_handoff", "renamed", "VERIFY", "browser_page_act 의 handoff_required");
    }


    /** 받지 않은 인자의 사유와 모델이 받는 글이다. 받았으면 실패한다. */
    private static String rejected(Supplier<?> call) {
        var rejected = catchThrowableOfType(McpArgumentsRejected.class, call::get);
        assertThat(rejected).isNotNull();
        return rejected.reason() + "\n" + rejected.guide().text();
    }
}
