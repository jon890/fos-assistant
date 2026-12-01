package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.Sha256;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 「브라우저 탭 닫기」 와 「브라우저 탭 열기」 승인 카드를 띄운다(docs/features/browser/agent-browser/design.md 의 「PR1 도구」).
 *
 * <p>닫기 카드는 탭마다 「제목 · 사이트」 한 줄을 보이고, 닫을 탭은 카드에 보이지 않는 실행 칸에 탭 번호와 주소 지문으로 둔다. 열기 카드는
 * 주소를 그대로 보이고, 그 주소가 카드 가림에 걸리면 사람이 다 보지 못하므로 카드를 띄우지 않는다. 화면 조작 카드(「PR3 화면 묶음 조작」)는
 * 단계마다 요소 이름과 넣을 글을 한 줄씩 보이고, 넣을 글이 가림에 걸리면 같은 까닭으로 띄우지 않는다.
 */
@Component
@RequiredArgsConstructor
class BrowserTabRequester implements BrowserTabRequests {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 카드 한 줄에 보일 제목의 글자 수 상한이다. */
    static final int MAX_TITLE = 80;
    private final ControlPlaneApprovals approvals;


    @Override
    public Map<String, Object> requestClose(CurrentUser user, Long originExecutionId, List<CdpTarget> tabs) {
        Map<String, String> args = new LinkedHashMap<>();
        args.put("tabs", tabs.stream().map(BrowserTabRequester::line).collect(Collectors.joining("\n")));
        args.put(ControlPlaneActions.BROWSER_TARGETS, tabs.stream()
            .map(tab -> tab.id() + ":" + BrowserTabControl.urlHash(tab.url()))
            .collect(Collectors.joining(",")));
        String target = tabs.stream().map(CdpTarget::id).sorted().collect(Collectors.joining(","));
        var request = approvals.request(user, originExecutionId, ControlPlaneActions.BROWSER_TAB_CLOSE, target, args);
        return answer(request.status(), "「브라우저 탭 닫기」 승인 카드를 띄웠다. 아직 닫지 않았다. 사용자가 카드에서 승인해야 닫힌다.");
    }


    @Override
    public Map<String, Object> requestOpen(CurrentUser user, Long originExecutionId, String url) {
        Map<String, String> args = new LinkedHashMap<>();
        args.put("url", url);
        if (ToolDetailRedactor.hidesArguments(JSON.writeValueAsString(args))) {
            return result(NOT_DISPLAYABLE, "주소의 일부가 카드에서 가려져 사용자가 다 볼 수 없어 카드를 띄우지 않았다. 열지 않았다고 알리고, "
                + "사용자가 직접 열도록 주소를 안내하지 않는다.");
        }
        var request = approvals.request(user, originExecutionId, ControlPlaneActions.BROWSER_TAB_OPEN,
            BrowserTabControl.urlHash(url), args);
        return answer(request.status(), "「브라우저 탭 열기」 승인 카드를 띄웠다. 아직 열지 않았다. 사용자가 카드에서 승인해야 열린다.");
    }


    @Override
    public Map<String, Object> requestAct(CurrentUser user, Long originExecutionId, BrowserActRequest request) {
        List<Map<String, Object>> plan = request.steps().stream().map(row -> {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("ref", row.step().ref());
            step.put("type", row.step().type());
            step.put("text", row.step().text());
            return step;
        }).toList();
        Map<String, String> args = new LinkedHashMap<>();
        args.put("page", clean(request.title(), "(제목 없음)") + " · " + request.site());
        List<String> lines = new ArrayList<>();
        for (BrowserActRequest.Step row : request.steps()) {
            String label = clean(row.label(), row.step().type() ? "(이름 없는 칸)" : "(이름 없는 단추)");
            lines.add((lines.size() + 1) + ". " + (row.step().type()
                ? "「" + label + "」 에 「" + shown(row.step().text()) + "」 넣기"
                : "「" + label + "」 누르기"));
        }
        if (!lines.isEmpty()) {
            args.put("steps", String.join("\n", lines));
        }
        if (request.stopLabel() != null) {
            args.put("stop", "「" + clean(request.stopLabel(), "(이름 없는 단추)") + "」 는 누르지 않고 멈춰서 직접 하시도록 넘겨 드려요");
            args.put("stop_at", "true");
        }
        // 카드에 보일 칸이 가림에 걸리면 사람이 다 보지 못하므로 띄우지 않는다
        if (ToolDetailRedactor.hidesArguments(JSON.writeValueAsString(args))) {
            return result(TEXT_NOT_DISPLAYABLE, "카드에 보일 글(넣을 글이나 화면의 이름)의 일부가 가려져 사용자가 다 볼 수 없어 카드를 띄우지 않았다. "
                + "넣지 않았다고 알리고, 그 칸은 사용자가 직접 채우도록 안내한다.");
        }
        args.put("tab_id", request.tabId());
        args.put("screen", request.screen());
        args.put("plan", JSON.writeValueAsString(plan));
        String target = Sha256.hex(request.tabId() + "\n" + request.screen() + "\n" + args.get("plan") + "\n" + args.containsKey("stop_at"));
        var approval = approvals.request(user, originExecutionId, ControlPlaneActions.BROWSER_PAGE_ACT, target, args);
        return answer(approval.status(), "「브라우저 화면 조작」 승인 카드를 띄웠다. 아직 아무것도 하지 않았다. 사용자가 카드에서 승인해야 그 순서대로 한다.");
    }


    private static Map<String, Object> answer(ActionStatus status, String requested) {
        if (status == ActionStatus.PENDING) {
            return result(REQUESTED, requested);
        }
        return result(CLOSED, "같은 요청의 승인 카드가 이미 끝났다(" + status.name() + "). 다시 하려면 사용자의 다음 요청에서 부른다.");
    }


    /** 카드의 한 줄이다. 사이트는 서버가 주소에서 꺼낸 호스트다. 제목은 페이지가 정한 글이라 사이트와 함께 보인다. */
    static String line(CdpTarget tab) {
        return clean(tab.title(), "(제목 없음)") + " · " + host(tab.url());
    }


    /** 카드 줄에 보일 넣을 글이다. 글 안의 줄바꿈이 단계 번호 줄처럼 보이지 않게 줄마다 「⏎ 」 를 붙인다. */
    private static String shown(String text) {
        return text.replaceAll("\\r\\n|\\r|\\n", "\n   ⏎ ");
    }


    /** 페이지가 정한 글이다. 줄바꿈으로 카드에 가짜 줄을 만들지 못하게 제어 문자와 공백을 한 칸으로 줄이고 자른다. */
    private static String clean(String value, String empty) {
        String text = value == null ? "" : value.replaceAll("[\\p{Cntrl}\\p{Z}\\s]+", " ").strip();
        return text.isEmpty() ? empty : text.length() > MAX_TITLE ? text.substring(0, MAX_TITLE) + "…" : text;
    }


    private static String host(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "(주소 없음)" : host;
        } catch (IllegalArgumentException ex) {
            return "(주소 없음)";
        }
    }


    private static Map<String, Object> result(String status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", message);
        return body;
    }
}
