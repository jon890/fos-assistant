package com.bifos.assistant.mcp.browser.application.support;

import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 창에 답한 결과를 비서에게 줄 도구 결과로 바꾼다. 까닭마다 다음에 할 일을 하나씩 준다.
 *
 * <p>답했거나 답이 갔을 수 있으면 고른 답을 담고 화면을 읽게 한다. 다시 답하면 이어서 뜬 다른 창에 답할 수 있어서다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DialogAnswerReplies {
    /** 사람이 가져갔거나 브라우저가 꺼진 결과는 조작과 같은 안내를 쓰므로 부르는 쪽이 먼저 답한다. */
    public static Map<String, Object> reply(McpBrowserTabDefinitions resources, DialogAnswered answered) {
        return switch (answered.status()) {
            case ANSWERED -> sent(resources, answered, "dialog_answered", BrowserToolText.DIALOG_ANSWER_DONE_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_DONE_NEXT);
            case UNKNOWN -> sent(resources, answered, "dialog_answer_unknown", BrowserToolText.DIALOG_ANSWER_UNKNOWN_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_UNKNOWN_NEXT);
            case CHANGED -> refused(resources, answered, "dialog_changed", BrowserToolText.DIALOG_ANSWER_CHANGED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_CHANGED_NEXT);
            case WATCHED -> refused(resources, answered, "dialog_watched", BrowserToolText.DIALOG_ANSWER_WATCHED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_WATCHED_NEXT);
            case HUMAN_ONLY -> refused(resources, answered, "dialog_human_only", BrowserToolText.DIALOG_ANSWER_HUMAN_ONLY_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_HUMAN_ONLY_NEXT);
            case NOT_ALLOWED -> refused(resources, answered, "dialog_not_allowed", BrowserToolText.DIALOG_ANSWER_NOT_ALLOWED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_NOT_ALLOWED_NEXT);
            case INVALID_TEXT -> refused(resources, answered, "dialog_invalid_text", BrowserToolText.DIALOG_ANSWER_INVALID_TEXT_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_INVALID_TEXT_NEXT);
            case NOT_LOGGED -> refused(resources, answered, "not_logged", BrowserToolText.DIALOG_ANSWER_NOT_LOGGED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_NOT_LOGGED_NEXT);
            case TAKEN, BROWSER_STOPPED -> throw new IllegalArgumentException("unexpected dialog answer status " + answered.status());
        };
    }


    private static Map<String, Object> sent(McpBrowserTabDefinitions resources, DialogAnswered answered, String status, BrowserToolText message,
        BrowserToolText next) {
        return McpToolService.waiting(Map.of("status", status, "answer", answered.accept() ? "accept" : "cancel", "message", resources.text(message)),
            ToolFailureText.alternative(status, resources.text(next)));
    }


    private static Map<String, Object> refused(McpBrowserTabDefinitions resources, DialogAnswered answered, String status, BrowserToolText message,
        BrowserToolText next) {
        Map<String, Object> body = new LinkedHashMap<>(Map.of("status", status, "message", resources.text(message)));
        return McpToolService.jsonFailure(McpBrowserActPlan.withDialogs(resources, body, answered.dialogs()),
            ToolFailureText.alternative(status, resources.text(next)));
    }
}
