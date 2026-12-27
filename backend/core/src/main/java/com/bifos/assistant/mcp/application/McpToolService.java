package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@Slf4j
@RequiredArgsConstructor
public class McpToolService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final ToolFailureText INVALID_CONTEXT = ToolFailureText.askUser("호출 맥락을 확인할 수 없습니다. 새 대화에서 다시 시도해 주세요.");
    /** 서버 쪽 실패의 다음 방법이다. 같은 호출을 다시 부르지 않는다(docs/features/agent/tool-fallback/spec.md 의 DECISION10). */
    public static final String SERVER_FAILURE_NEXT = "다른 도구가 있으면 그것으로 해 보고, 없으면 잠시 뒤 다시 해 달라고 알린다";
    /** 인자 오류 도구 결과의 {@code code} 칸이다. fos-ctx 실행 기록이 이 값을 오류 종류로 보낸다. */
    private static final String INVALID_PARAMS = "invalid_params";
    private static final ToolFailureText NOT_ALLOWED_IN_CHECK = ToolFailureText.askUser("먼저 살펴보기에서는 쓸 수 없는 도구입니다.");
    /** 비밀값을 담은 기억 쓰기의 결과 글이다. 실패가 아니라 모델이 사용자에게 까닭을 알리게 한다(ADR-20261204 / memory-auto-save). */
    public static final String SECRET_REFUSED = "status=secret_refused. 비밀값(신분번호, 계좌와 카드 번호, 비밀번호와 PIN)은 기억하지 않는다. 저장하지 않았다. "
        + "답에서 까닭을 말하고, 로그인 정보는 외부 서비스 연결이나 브라우저의 로그인 저장에 두라고 안내한다.";
    private final McpToolCatalog catalog;


    public List<Map<String, Object>> tools() {
        return catalog.tools();
    }


    /** 그 도구를 부를 수 있는 조건이다. */
    public Set<McpToolRule> rulesOf(McpToolName toolName) {
        return catalog.rulesOf(toolName);
    }


    /**
     * 요청자를 정하지 못한 호출의 도구 결과다.
     * <p>서명 오류, profile 불일치, 부모 없음, 부모 둘 이상, 사용자 없음을 모두 이 결과 하나로 답한다(ADR-032).
     */
    public Map<String, Object> invalidContext() {
        return failure(INVALID_CONTEXT);
    }


    /** 먼저 살펴보기 트리에서 받지 않는 도구를 부른 호출의 도구 결과다. 도구는 돌리지 않는다(ADR-080). */
    public Map<String, Object> notAllowedInCheck() {
        return failure(NOT_ALLOWED_IN_CHECK);
    }


    /** 하루 정리 트리에서 기억 도구 밖의 도구를 부른 호출의 도구 결과다. 도구는 돌리지 않는다(ADR-20261204 / memory-job-runs). */
    public Map<String, Object> notAllowedInProfileSeed() {
        return failure(ToolFailureText.askUser("프로필을 나누는 실행에서는 도구를 쓸 수 없다. 입력으로 받은 글만 보고 답한다."));
    }


    /**
     * 하루 정리 트리에서 종류를 주거나 바꾸려 한 호출의 도구 결과다. 정리를 멈추지 않고 이어 가게 다음 일을 알린다.
     *
     * @param kindsOnly 종류만 바꾸는 도구면 참이다. 저장 도구면 거짓이고 종류를 빼고 다시 부르게 한다
     */
    public Map<String, Object> noKindsInOrganize(boolean kindsOnly) {
        return failure(kindsOnly
            ? ToolFailureText.alternative("기억 정리에서는 종류(kinds)를 바꾸지 않는다. 바꾸지 않았다.", "이 도구를 다시 부르지 않고 남은 정리를 이어 간다")
            : ToolFailureText.alternative("기억 정리에서는 종류(kinds)를 주지 않는다. 저장하지 않았다.",
                "kinds 없이 같은 호출을 다시 부른다. 합치면 옛 문서의 종류를 저절로 이어받는다"));
    }


    /** 하루 정리 트리가 새 루트 실행으로 이어지는 도구(로그인 부탁, 예약 작업 바꾸기)를 부른 호출의 도구 결과다. 도구는 돌리지 않는다. */
    public Map<String, Object> opensNoRunInOrganize() {
        return failure(ToolFailureText.alternative(
            "하루 정리는 바깥 서비스를 읽기만 한다. 로그인을 부탁하거나 예약 작업을 만들고 바꾸지 않는다.",
            "이 도구를 다시 부르지 않는다. 읽지 못한 것에 걸린 문서는 그대로 두고 기억 정리를 이어 간다"));
    }


    public Map<String, Object> memoryWriteInPromotedWork() {
        return failure(ToolFailureText.alternative("예약 작업이나 아침 브리핑에서 올라온 일은 기억을 읽기만 한다.", "기억을 쓰지 않고 일을 이어 간다. 카드 답에 저장 결과로 적힌 것 밖에는 저장하거나 고치거나 지우지 않았다고 결과에 적는다"));
    }


    /** 사람이 시작한 일의 결과를 전하는 답이 예매와 딸린 기록의 묶음 말고 다른 기억을 쓰려 한 호출의 도구 결과다. 묶음의 보관과 옛 문서 대신하기도 든다. */
    public Map<String, Object> onlyLinkedRecordInResultAnswer() {
        return failure(ToolFailureText.alternative(
            "맡긴 일의 결과를 전하는 답에서는 딸린 기록 묶음만 knowledge_write 로 새로 쓰거나 고칠 수 있다. 보관하거나 옛 문서를 대신하지 못하고, 다른 문서와 기억은 쓰지 못한다.",
            "묶음이면 replaces 없이 knowledge_write 로 쓴다. 그 밖의 것은 쓰지 않고, 일의 결과에 카드에서 저장했다고 적힌 것 밖에는 저장하거나 고치거나 지우지 않았다고 답에 적는다"));
    }


    /** 등록부로 부른 도구의 결과를 MCP 의 모양으로 바꾼다. */
    public static Map<String, Object> result(McpToolResult result) {
        return toolResult(result.text(), result.error());
    }


    /**
     * 받지 않은 인자의 도구 결과다. 글은 {@code {"code":"invalid_params","reason":…,"message":…,"next":…}} JSON 이고, {@code next} 가 REQ3 의 끝 줄이다.
     *
     * @param extra 그 도구의 결과에 더할 칸. 저장 도구면 저장 여부와 상태이고 아니면 비어 있다
     */
    public static Map<String, Object> rejectedArguments(McpArgumentsRejected rejected, Map<String, Object> extra) {
        String text = rejected.guide().text();
        int last = text.lastIndexOf('\n');
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", INVALID_PARAMS);
        fields.put("reason", rejected.reason());
        fields.put("message", last < 0 ? text : text.substring(0, last));
        fields.putAll(extra);
        String next = last < 0 ? "" : text.substring(last + 1);
        return jsonFailure(fields, next.startsWith(ToolFailureText.NEXT_PREFIX)
            ? ToolFailureText.alternative("", next.substring(ToolFailureText.NEXT_PREFIX.length()))
            : ToolFailureText.askUser(""));
    }


    public static Map<String, Object> success(String text) {
        return toolResult(text, false);
    }


    /** 끝 줄이 있는 실패 글만 받는다(docs/features/agent/tool-fallback/spec.md 의 REQ3). */
    public static Map<String, Object> failure(ToolFailureText failure) {
        return toolResult(failure.text(), true);
    }


    /** 저장 도구의 글로 된 결과 앞에 저장 여부 줄을 붙인다. {@code isError} 와 나머지 글은 그대로다. */
    public static Map<String, Object> saveResult(MemorySaveStatus status, Map<String, Object> result) {
        return toolResult(status.line() + "\n" + textOf(result), Boolean.TRUE.equals(result.get("isError")));
    }


    /** 글 하나로 된 도구 결과의 글이다. */
    static String textOf(Map<String, Object> result) {
        return String.valueOf(((Map<?, ?>)((List<?>)result.get("content")).getFirst()).get("text"));
    }


    /** 실패를 JSON 글로 돌려주는 도구의 결과다. 글 끝에 줄을 붙이면 JSON 이 깨지므로 같은 끝 줄을 {@code next} 칸에 넣는다. */
    public static Map<String, Object> jsonFailure(Map<String, ?> fields, ToolFailureText next) {
        return jsonFailure(fields, next, false);
    }


    /**
     * 잘못이 아니라 기다리거나 사람이 답하면 풀리는 상태의 결과다. {@link #jsonFailure} 와 같은 칸을 주되 {@code isError} 가 아니다. Hermes 는 같은 서버의 {@code isError}
     * 결과가 이어지면 그 서버의 도구를 모두 잠시 막으므로, 기다리며 다시 읽는 호출이 다른 도구를 막지 않게 한다(hermes/docs/contract/tool-hooks.md 의 「MCP 서버 일시 정지」).
     */
    public static Map<String, Object> waiting(Map<String, ?> fields, ToolFailureText next) {
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("next", next.endLine());
        return success(JSON.writeValueAsString(body));
    }


    /** @param external 외부 서비스에서 온 글이 들어 있어 {@code <external-data>} 로 감싸야 하는가 */
    public static Map<String, Object> jsonFailure(Map<String, ?> fields, ToolFailureText next, boolean external) {
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("next", next.endLine());
        String json = JSON.writeValueAsString(body);
        return toolResult(external ? ExternalData.wrap(json) : json, true);
    }


    private static Map<String, Object> toolResult(String text, boolean error) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", text)));
        result.put("isError", error);
        return result;
    }


    /** 한 번 더 시도할 후보인가. 기준은 {@link RetryFailure#temporary} 가 갖는다. */
    public static boolean temporaryFailure(RuntimeException failure) {
        return RetryFailure.temporary(failure);
    }


    public static Map<String, Object> retryServerFailure(RunRetryBudget budget, McpCaller caller, String tool) {
        return retryServerFailure(budget, caller, tool, "unavailable");
    }


    public static Map<String, Object> retryServerFailure(RunRetryBudget budget, McpCaller caller, String tool, String status) {
        return retryFailure(budget, caller, tool, Map.of("code", "INTERNAL_ERROR", "status", status), RetryFailure.SERVER_ERROR,
            RetryFailure.SERVER_MESSAGE, RetryFailure.SERVER_NEXT);
    }


    public static Map<String, Object> retryFailure(RunRetryBudget budget, McpCaller caller, String status, String reason, String message, String next) {
        return retryFailure(budget, caller, status, Map.of("status", status), reason, message, next);
    }


    public static Map<String, Object> recheckFailure(RunRetryBudget budget, McpCaller caller, String tool, String code, String message, String next) {
        return retryFailure(budget, caller, tool, Map.of("code", code), "state_changed", message, next);
    }


    private static Map<String, Object> retryFailure(RunRetryBudget budget, McpCaller caller, String key, Map<String, String> fields, String reason, String message, String next) {
        boolean retry = budget.take(caller.executionId(), key + "/" + reason);
        return retryResult(fields, retry, reason, message, retry ? ToolFailureText.alternative(message, next) : ToolFailureText.askUser(message));
    }


    /** 카드처럼 다음 방법이 달라져도 원래 응답의 연결 정보와 재시도 상한을 함께 돌려준다. */
    public static Map<String, Object> retryResult(Map<String, ?> fields, boolean retry, String reason, String message, ToolFailureText next) {
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("reason", retry ? reason : "retry_exhausted");
        body.put("message", message);
        body.put("remaining_attempts", retry ? 1 : 0);
        body.put("retry_after_seconds", retry ? 2 : 0);
        return jsonFailure(body, next);
    }
}
