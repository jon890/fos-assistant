package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 모델이 낸 단계를 방금 읽은 화면과 맞춰 본다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 비밀번호·인증 칸에는
 * 글자를 넣지 않고, 사람만 할 단추는 마지막 단계일 때만 받아 그 앞에서 멈출 곳으로 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class McpBrowserActPlan {

    /** 글자를 넣을 수 있는 입력 칸 종류다. 고르기·파일 칸과 체크 칸은 누르기로 다룬다. */
    private static final Set<String> TEXT_INPUTS = Set.of("text", "search", "email", "tel", "url", "number");
    private static final Set<String> TEXT_KINDS = Set.of("textarea", "editor");


    /** 카드 없이 거절할 까닭이다. 받을 수 있으면 비어 있다. */
    static Optional<Map<String, String>> refusal(PageRead read, List<PageStep> steps) {
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Optional<Map<String, Object>> element = read.element(step.ref());
            if (element.isEmpty()) {
                return refuse("unknown_element", (i + 1) + "번째 단계의 ref 가 지금 화면에 없다. browser_page_read 로 다시 읽고 그 ref 로 부른다.");
            }
            boolean humanOnly = Boolean.TRUE.equals(element.get().get("human_only"));
            if (step.type() && humanOnly) {
                return refuse("human_only", "비밀번호·인증·카드 칸은 사람이 직접 넣는다. 카드를 띄우지 않았다. 사용자에게 그 칸을 직접 채워 달라고 알린다.");
            }
            if (humanOnly && i < steps.size() - 1) {
                return refuse("human_only_not_last", "사람만 할 단추(human_only)는 마지막 단계로만 둔다. 그 앞에서 멈추고 사람에게 넘긴다.");
            }
            if (step.type() && !typable(element.get())) {
                return refuse("invalid_step", (i + 1) + "번째 단계를 할 수 없는 요소다. 글자는 읽기 전용이 아닌 입력 칸과 편집기에만 넣는다.");
            }
        }
        return Optional.empty();
    }


    /**
     * 카드에 넣을 것이다. {@link #refusal} 이 비어 있을 때만 부른다. 마지막 단계가 사람만 할 단추면 멈출 곳으로 뺀다. 지문은 남은 단계의 대상
     * 요소로 만든다. 멈출 단추는 누르지 않으므로 넣지 않는다.
     */
    static BrowserActRequest request(PageRead read, String tabId, List<PageStep> steps) {
        List<BrowserActRequest.Step> rows = new ArrayList<>();
        String stop = null;
        for (PageStep step : steps) {
            Map<String, Object> element = read.element(step.ref()).orElseThrow();
            String label = String.valueOf(element.getOrDefault("label", ""));
            if (Boolean.TRUE.equals(element.get("human_only"))) {
                stop = label;
            } else {
                rows.add(new BrowserActRequest.Step(step, label));
            }
        }
        String screen = read.screen(rows.stream().map(row -> row.step().ref()).toList());
        return new BrowserActRequest(tabId, screen, read.title(), read.site(), rows, stop);
    }


    private static boolean typable(Map<String, Object> element) {
        Object kind = element.get("kind");
        if (Boolean.TRUE.equals(element.get("readonly"))) {
            return false;
        }
        return TEXT_KINDS.contains(kind) || "input".equals(kind) && TEXT_INPUTS.contains(element.getOrDefault("input_type", "text"));
    }


    private static Optional<Map<String, String>> refuse(String status, String message) {
        return Optional.of(Map.of("status", status, "message", message));
    }
}
