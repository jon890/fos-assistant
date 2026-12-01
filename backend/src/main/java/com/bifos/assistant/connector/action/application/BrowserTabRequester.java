package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 「브라우저 화면 조작」 승인 카드를 띄운다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」).
 *
 * <p>카드는 단계마다 요소 이름과 할 일을 한 줄씩 보인다. 켜고 끄는 대상은 「켜기」, 「끄기」, 고르기는 고를 선택지 이름, 여러 줄 글은 들여 쓴 글
 * 그대로다(docs/features/profile-browser-sync/design.md 의 「두 번째 PR 문단 나눔과 고르기」). 넣을 글이나 선택지 이름이 카드 가림에 걸리면
 * 사람이 다 보지 못하므로 카드를 띄우지 않는다. 탭 열기와 닫기는 카드 없이 한다.
 */
@Component
@RequiredArgsConstructor
class BrowserTabRequester implements BrowserTabRequests {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 카드 한 줄에 보일 제목의 글자 수 상한이다. */
    static final int MAX_TITLE = 80;
    private final ControlPlaneApprovals approvals;


    @Override
    public Map<String, Object> requestAct(CurrentUser user, Long originExecutionId, BrowserActRequest request) {
        List<Map<String, Object>> plan = request.steps().stream().map(row -> {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("ref", row.step().ref());
            step.put("action", row.step().action().name().toLowerCase(Locale.ROOT));
            if (row.step().typing()) {
                step.put("text", row.step().text());
            }
            if (row.step().action() == PageStep.Action.SELECT) {
                step.put("option", row.step().option());
            }
            return step;
        }).toList();
        Map<String, String> args = new LinkedHashMap<>();
        args.put("page", clean(request.title(), "(제목 없음)") + " · " + request.site());
        List<String> lines = new ArrayList<>();
        for (BrowserActRequest.Step row : request.steps()) {
            lines.add((lines.size() + 1) + ". " + line(row));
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


    /**
     * 단계 하나의 카드 줄이다. 여러 줄 글은 「「이름」 에 넣기」 아래에 글을 두 칸 들여 써서 다음 단계 줄과 섞여 보이지 않게 한다. 켜고 끄는 대상은 지금
     * 상태를 뒤집는 「끄기」, 「켜기」 로 보이고, 상태를 모르면 「누르기」 다. 라디오 단추는 눌러도 꺼지지 않으므로 「고르기」 다.
     */
    private static String line(BrowserActRequest.Step row) {
        PageStep step = row.step();
        String label = clean(row.label(), step.action() == PageStep.Action.CLICK ? "(이름 없는 단추)" : "(이름 없는 칸)");
        return switch (step.action()) {
            case TYPE -> step.text().matches("(?s).*[\\r\\n].*")
                ? "「" + label + "」 에 넣기\n" + step.text().lines().map(each -> "  " + each).collect(Collectors.joining("\n"))
                : "「" + label + "」 에 「" + step.text() + "」 넣기";
            case SELECT -> "「" + label + "」 에서 「" + clean(step.option(), "(이름 없는 선택지)") + "」 고르기";
            case CLICK -> row.radio() ? "「" + label + "」 고르기"
                : row.checked() == null ? "「" + label + "」 누르기"
                    : "「" + label + "」 " + (row.checked() ? "끄기" : "켜기");
        };
    }


    /** 페이지가 정한 글이다. 줄바꿈으로 카드에 가짜 줄을 만들지 못하게 제어 문자와 공백을 한 칸으로 줄이고 자른다. */
    private static String clean(String value, String empty) {
        String text = value == null ? "" : value.replaceAll("[\\p{Cntrl}\\p{Z}\\s]+", " ").strip();
        return text.isEmpty() ? empty : text.length() > MAX_TITLE ? text.substring(0, MAX_TITLE) + "…" : text;
    }


    private static Map<String, Object> result(String status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", message);
        return body;
    }
}
