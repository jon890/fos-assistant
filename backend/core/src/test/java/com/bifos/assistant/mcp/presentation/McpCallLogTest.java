package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class McpCallLogTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @AfterEach
    void clearMdc() {
        MDC.clear();
    }


    @Test
    @DisplayName("인자 오류는 고칠 방법을 담은 isError 도구 결과로 바뀌고 오류 종류 코드 invalid_params 를 갖는다")
    void turnsInvalidParamsIntoToolResult() {
        Map<String, Object> rpc = McpRpc.invalidParams(JSON.valueToTree(3), McpRpc.INVALID_ARGUMENTS);

        JsonNode answer = JSON.valueToTree(McpRpc.asToolResult(rpc, Map.of()));

        assertThat(answer.has("error")).isFalse();
        assertThat(answer.path("id").asInt()).isEqualTo(3);
        assertThat(answer.at("/result/isError").asBoolean()).isTrue();
        JsonNode text = JSON.readTree(answer.at("/result/content/0/text").asString());
        assertThat(text.path("code").asString()).isEqualTo("invalid_params");
        assertThat(text.path("reason").asString()).isEqualTo("invalid_arguments");
        assertThat(text.path("message").asString()).isEqualTo("인자 형식이 올바르지 않습니다.");
        assertThat(text.path("next").asString()).isEqualTo("다음 방법: 도구 설명의 인자 형식에 맞게 고쳐 다시 부른다");
    }


    @Test
    @DisplayName("사용자에게 알리는 끝 줄도 next 칸으로 옮기고 인자 오류가 아닌 답은 그대로 둔다")
    void keepsAskUserEndingAndOtherAnswers() {
        Map<String, Object> rpc = McpRpc.invalidParams(null, ToolFailureText.askUser("못 한다."), "bad_path");
        JsonNode text = JSON.readTree(JSON.valueToTree(McpRpc.asToolResult(rpc, Map.of())).at("/result/content/0/text").asString());
        Map<String, Object> notFound = McpRpc.error(null, -32601, ToolFailureText.askUser("Method not found"));

        assertThat(text.path("reason").asString()).isEqualTo("bad_path");
        assertThat(text.path("next").asString()).isEqualTo(ToolFailureText.ASK_USER);
        assertThat(McpRpc.asToolResult(notFound, Map.of())).isSameAs(notFound);
    }


    @Test
    @DisplayName("인자 오류는 도구 이름, 실행 번호, 도구 호출 번호, 인자 키 이름, 사유를 WARN 한 줄로 남기고 인자 값은 남기지 않는다")
    void logsRejectedArgumentsWithoutValues() {
        McpCaller caller = mock(McpCaller.class);
        when(caller.executionId()).thenReturn(10100L);
        when(caller.context()).thenReturn(new McpCallContext("root", "session", "call_aac474be"));
        JsonNode params = JSON.readTree("""
            {"name":"browser_page_read","arguments":{"purpose":"가격 확인","focus":"비밀 같은 본문","_fos_ctx":{"v":1}}}""");
        ListAppender<ILoggingEvent> appender = capture();

        McpCallLog.bind(caller);
        var rejection = McpArgumentsRejected.unknownField("steps[0]", "known");
        McpCallLog.rejected(params, McpRpc.invalidParams(null, rejection.guide(), rejection.reason()));

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.getFirst();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getMDCPropertyMap()).containsEntry("execution_id", "10100").containsEntry("tool_call_id", "call_aac474be");
        Map<String, Object> fields = event.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
        assertThat(fields).containsEntry("tool_name", "browser_page_read")
            .containsEntry("argument_keys", "purpose,focus")
            .containsEntry("reject_reason", "invalid_arguments");
        assertThat(event.getFormattedMessage()).contains("10100", "call_aac474be").doesNotContain("가격", "본문", "_fos_ctx", "steps[0]", "known");
    }


    @Test
    @DisplayName("인자 오류가 아닌 답은 로그를 남기지 않는다")
    void skipsOtherAnswers() {
        ListAppender<ILoggingEvent> appender = capture();

        McpCallLog.rejected(JSON.readTree("{\"name\":\"memory_read\",\"arguments\":{}}"), McpRpc.response(null, Map.of()));

        assertThat(appender.list).isEmpty();
    }


    @Test
    @DisplayName("영문 모양이 아니거나 긴 키는 물음표로, 상한을 넘는 키는 개수로만 남긴다")
    void masksUnreadableKeys() {
        var arguments = JSON.createObjectNode();
        arguments.put("ok_key", 1).put("한글 키", 1).put("a".repeat(65), 1).put("with space", 1);
        IntStream.range(0, McpCallLog.KEY_LIMIT).forEach(i -> arguments.put("k" + i, i));

        String keys = McpCallLog.argumentKeys(arguments);

        assertThat(keys).startsWith("ok_key,?,?,?,k0,").endsWith(",+4").doesNotContain("한글", "space");
        assertThat(McpCallLog.argumentKeys(JSON.valueToTree("글"))).isEmpty();
    }


    @Test
    @DisplayName("모양이 맞지 않는 도구 호출 번호는 로그 칸에 넣지 않는다")
    void skipsMalformedToolCallId() {
        McpCaller caller = mock(McpCaller.class);
        when(caller.executionId()).thenReturn(1L);
        when(caller.context()).thenReturn(new McpCallContext("root", "session", "call id with spaces"));

        McpCallLog.bind(caller);

        assertThat(MDC.get(McpCallLog.EXECUTION_ID)).isEqualTo("1");
        assertThat(MDC.get(McpCallLog.TOOL_CALL_ID)).isNull();
    }


    private static ListAppender<ILoggingEvent> capture() {
        Logger logger = (Logger)LoggerFactory.getLogger(McpCallLog.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }
}
