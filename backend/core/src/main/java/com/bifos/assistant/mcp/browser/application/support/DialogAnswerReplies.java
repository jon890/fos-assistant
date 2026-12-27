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
        Notice notice = switch (answered.status()) {
            case ANSWERED -> new Notice("dialog_answered", BrowserToolText.DIALOG_ANSWER_DONE_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_DONE_NEXT);
            case UNKNOWN -> new Notice("dialog_answer_unknown", BrowserToolText.DIALOG_ANSWER_UNKNOWN_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_UNKNOWN_NEXT);
            case CHANGED -> new Notice("dialog_changed", BrowserToolText.DIALOG_ANSWER_CHANGED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_CHANGED_NEXT);
            case WATCHED -> new Notice("dialog_watched", BrowserToolText.DIALOG_ANSWER_WATCHED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_WATCHED_NEXT);
            case HUMAN_ONLY -> new Notice("dialog_human_only", BrowserToolText.DIALOG_ANSWER_HUMAN_ONLY_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_HUMAN_ONLY_NEXT);
            case NOT_ALLOWED -> new Notice("dialog_not_allowed", BrowserToolText.DIALOG_ANSWER_NOT_ALLOWED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_NOT_ALLOWED_NEXT);
            case INVALID_TEXT -> new Notice("dialog_invalid_text", BrowserToolText.DIALOG_ANSWER_INVALID_TEXT_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_INVALID_TEXT_NEXT);
            case NOT_LOGGED -> new Notice("not_logged", BrowserToolText.DIALOG_ANSWER_NOT_LOGGED_MESSAGE,
                BrowserToolText.DIALOG_ANSWER_NOT_LOGGED_NEXT);
            case TAKEN, BROWSER_STOPPED -> throw new IllegalArgumentException("unexpected dialog answer status " + answered.status());
        };
        Map<String, Object> body = new LinkedHashMap<>(Map.of("status", notice.status(), "message", resources.text(notice.message())));
        ToolFailureText next = ToolFailureText.alternative(notice.status(), resources.text(notice.next()));
        return switch (answered.status()) {
            case ANSWERED, UNKNOWN -> {
                body.put("answer", answered.accept() ? "accept" : "cancel");
                yield McpToolService.waiting(body, next);
            }
            default -> McpToolService.jsonFailure(McpBrowserActPlan.withDialogs(resources, body, answered.dialogs()), next);
        };
    }


    private record Notice(String status, BrowserToolText message, BrowserToolText next) {
    }
}
