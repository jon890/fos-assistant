package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델이 낸 단계를 방금 읽은 화면과 맞춰 본다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 비밀번호·인증 칸에는
 * 글자를 넣지 않고, 사람만 할 단추는 마지막 단계일 때만 받아 그 앞에서 멈출 곳으로 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class McpBrowserActPlan {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<PageReadStatus, String> READ_FAILURES = Map.of(
        PageReadStatus.BROWSER_STOPPED, "브라우저가 꺼져 있다. 켜지 않았다.",
        PageReadStatus.UNKNOWN_TAB, "지금 그 화면에 접근할 수 없다. 다른 작업이 사용 중일 수 있다.",
        PageReadStatus.NON_PUBLIC_ADDRESS, "공개 웹이 아닌 주소라 열지 않았어요.",
        PageReadStatus.PAGE_CHANGED, "읽는 사이 화면이 바뀌었다. 읽은 것을 버렸다.",
        PageReadStatus.PAGE_UNREACHABLE, "그 주소에 접속하지 못했다. 브라우저가 오류 화면을 띄웠다. 같은 주소를 되풀이해 열지 않는다.",
        PageReadStatus.SECRET_VISIBLE, "인증번호·카드 칸에 값이 보이거나, 비밀 칸을 검사하지 못한 화면이 끼워져 있어 사진을 찍지 않았다.",
        PageReadStatus.TOO_LARGE, "화면 사진이 너무 커서 버렸다. browser_page_read 로 글을 읽는다.");
    /** 아무 주소도 열지 않은 화면의 주소 머리다. 브라우저가 처음 띄우는 빈 화면과 새 탭 화면이다. */
    private static final List<String> BLANK_SCREENS = List.of("about:blank", "chrome://newtab", "chrome://new-tab-page");
    /** 글자를 넣을 수 있는 입력 칸 종류다. 고르기·파일 칸과 체크 칸은 누르기로 다룬다. */
    private static final Set<String> TEXT_INPUTS = Set.of("text", "search", "email", "tel", "url", "number");
    private static final Set<String> TEXT_KINDS = Set.of("textarea", "editor");


    static Optional<Map<String, Object>> noConversation(McpCaller caller) {
        if (caller.originExecution().conversationId() != null) {
            return Optional.empty();
        }
        return Optional.of(McpToolService.jsonFailure(
            Map.of("status", "no_conversation", "message", "조작 결과를 알릴 대화가 없는 실행이라 화면을 조작하지 않았다."),
            ToolFailureText.askUser("no_conversation")));
    }


    /** 읽기 실패와 같은 까닭(꺼짐, 없는 탭, 공개 웹이 아닌 주소 같은)의 도구 결과다. */
    static Map<String, Object> readFailure(PageReadStatus read) {
        String status = (read == PageReadStatus.UNKNOWN_TAB ? PageReadStatus.PAGE_CHANGED : read).name().toLowerCase(Locale.ROOT);
        return McpToolService.jsonFailure(Map.of("status", status, "message", READ_FAILURES.get(read)),
            read == PageReadStatus.NON_PUBLIC_ADDRESS || read == PageReadStatus.PAGE_UNREACHABLE ? ToolFailureText.askUser(status)
                : read == PageReadStatus.SECRET_VISIBLE || read == PageReadStatus.TOO_LARGE
                    ? ToolFailureText.alternative(status, "사진을 다시 찍지 않고 browser_page_read 로 글을 읽는다")
                    : ToolFailureText.alternative(status, "browser_page_read 로 지금 화면을 다시 확인한다"));
    }


    /**
     * 지금 화면이 아직 아무 주소도 열지 않은 빈 화면이면 그 결과다. 새로 켠 브라우저의 첫 화면이 이렇다. 공개 웹이 아닌 주소로 거절하면 모델이 주소를 받고도 열지 않고
     * 멈추므로, 열기 도구로 주소를 열라고 안내한다(docs/features/browser/agent-browser/design.md 의 「빈 화면」).
     */
    static Optional<Map<String, Object>> blankScreen(String url) {
        if (url != null && !url.isBlank() && BLANK_SCREENS.stream().noneMatch(url::startsWith)) {
            return Optional.empty();
        }
        return Optional.of(McpToolService.jsonFailure(
            Map.of("status", "no_page_open", "message", "아직 아무 주소도 열지 않은 빈 화면이다. 읽거나 조작할 것이 없다. 브라우저는 켜져 있고 고장이 아니다."),
            ToolFailureText.alternative("no_page_open", "browser_page_open 으로 볼 주소를 연 뒤 browser_page_read 로 읽는다")));
    }


    /** 누르기 단계의 링크가 OAuth 승인 요청 주소로 가면 그 결과다(in-chat-login 설계 「PR9 비서 도구 거절」 의 탭 열기). 아니면 빈 값이다. */
    static Optional<Map<String, Object>> oauthLink(PageRead read, List<PageStep> steps) {
        boolean authorize = steps.stream().filter(step -> step.action() == PageStep.Action.CLICK)
            .map(step -> read.element(step.ref()).map(element -> element.get(PageRead.HREF)).orElse(null))
            .anyMatch(href -> href instanceof String url && OAuthRequests.authorize(url));
        return authorize ? Optional.of(LoginScreenGuard.oauthRefusal()) : Optional.empty();
    }


    /** 단계들이 누르거나 글자를 넣으려는 요소 번호다. 조작 앞 판단이 그 요소를 화면 요약에 꼭 담는다(in-chat-login 설계 「PR9 비서 도구 거절」). */
    static List<String> refs(List<PageStep> steps) {
        return steps.stream().map(PageStep::ref).filter(ref -> ref != null && !ref.isBlank()).distinct().toList();
    }


    static Optional<Map<String, Object>> refusal(PageRead read, List<PageStep> steps) {
        return refusal(read, steps, false);
    }


    static BrowserActRequest request(PageRead read, String tabId, List<PageStep> steps) {
        return request(read, tabId, steps, false);
    }


    /** 카드 없이 거절할 까닭이다. 받을 수 있으면 비어 있다. */
    static Optional<Map<String, Object>> refusal(PageRead read, List<PageStep> steps, boolean handoff) {
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Optional<Map<String, Object>> element = read.element(step.ref());
            if (element.isEmpty()) {
                return refuse("unknown_element", (i + 1) + "번째 단계의 ref 가 지금 화면에 없다. browser_page_read 로 다시 읽고 그 ref 로 부른다.");
            }
            boolean humanOnly = Boolean.TRUE.equals(element.get().get("human_only")) || handoff && i == steps.size() - 1;
            if (step.action() != PageStep.Action.CLICK && humanOnly) {
                return refuse("human_only", "비밀번호·인증·카드 칸은 사람이 직접 넣는다. 카드를 띄우지 않았다. 사용자에게 그 칸을 직접 채워 달라고 알린다.");
            }
            if (humanOnly && i < steps.size() - 1) {
                return refuse("human_only_not_last", "사람만 할 단추(human_only)는 마지막 단계로만 둔다. 그 앞에서 멈추고 사람에게 넘긴다.");
            }
            if (step.typing() && !typable(element.get())) {
                return refuse("invalid_step", (i + 1) + "번째 단계를 할 수 없는 요소다. 글자는 읽기 전용이 아닌 입력 칸과 편집기에만 넣는다.");
            }
            if (step.typing() && "input".equals(element.get().get("kind")) && step.text().matches("(?s).*[\\r\\n].*")) {
                // 한 줄 칸에 Enter 를 보내면 양식을 제출할 수 있다(profile-browser-sync 설계 DECISION12)
                return refuse("invalid_step", (i + 1) + "번째 단계의 글에 줄바꿈이 있다. 한 줄 입력 칸에는 줄바꿈을 넣지 않는다. 줄바꿈을 빼고 다시 부른다.");
            }
            if (step.action() == PageStep.Action.CLICK && Boolean.TRUE.equals(element.get().get("radio"))
                && Boolean.TRUE.equals(element.get().get("checked"))) {
                // 이미 고른 라디오 단추는 다시 눌러도 꺼지지 않는다
                return refuse("invalid_step", (i + 1) + "번째 단계는 이미 고른 라디오 단추다. 다시 눌러도 꺼지지 않는다. 바꾸려면 다른 선택지를 누른다.");
            }
            if (step.action() == PageStep.Action.SELECT) {
                Optional<Map<String, Object>> invalid = selectRefusal(element.get(), step.option(), i + 1);
                if (invalid.isPresent()) {
                    return invalid;
                }
            }
        }
        return Optional.empty();
    }


    /**
     * 카드에 넣을 것이다. {@link #refusal} 이 비어 있을 때만 부른다. 마지막 단계가 사람만 할 단추면 멈출 곳으로 뺀다. 지문은 남은 단계의 대상
     * 요소로 만든다. 멈출 단추는 누르지 않으므로 넣지 않는다.
     */
    static BrowserActRequest request(PageRead read, String tabId, List<PageStep> steps, boolean handoff) {
        List<BrowserActRequest.Step> rows = new ArrayList<>();
        String stop = null;
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Map<String, Object> element = read.element(step.ref()).orElseThrow();
            String label = String.valueOf(element.getOrDefault("label", ""));
            if (Boolean.TRUE.equals(element.get("human_only")) || handoff && i == steps.size() - 1) {
                stop = label;
            } else {
                // 켜고 끄는 요소의 누르기는 카드에 「끄기」, 「켜기」 로 보인다(design DECISION14)
                // 라디오 단추는 끄기·켜기가 아니라 고르기라 켜짐 상태를 넘기지 않는다
                Boolean checked = step.action() == PageStep.Action.CLICK && Boolean.TRUE.equals(element.get("toggle"))
                    && !Boolean.TRUE.equals(element.get("radio")) && element.get("checked") instanceof Boolean value ? value : null;
                rows.add(new BrowserActRequest.Step(step, label, checked));
            }
        }
        String screen = read.screen(rows.stream().map(row -> row.step().ref()).toList());
        return new BrowserActRequest(tabId, screen, read.title(), read.site(), rows, stop);
    }


    /** 화면을 조작하고, 실제로 사람 몫에서 멈춘 경우에만 넘기기 카드를 띄운다. */
    static Map<String, Object> execute(BrowserPageActs acts, BrowserTabRequests requests, McpCaller caller, BrowserActRequest request,
        PageActLog actLog, PageActScreen view) {
        boolean stop = request.stopLabel() != null;
        PageActResult result = acts.act(caller.user().id(), view, request.screen(),
            request.steps().stream().map(BrowserActRequest.Step::step).toList(), stop, actLog);
        String status = result.status().name().toLowerCase(Locale.ROOT);
        if (result.status() == PageActStatus.HANDED_OFF) {
            return handOff(requests, caller, request.tabId(), result.done());
        }
        Map<String, Object> body = Map.of("status", status, "done", result.done(), "site", request.site(), "message",
            "browser_page_read 로 화면을 다시 읽어 작업 결과를 확인한다. 끝나지 않았으면 현재 화면을 보고 이어서 한다.");
        return result.status() == PageActStatus.DONE ? McpToolService.success(JSON.writeValueAsString(body))
            : McpToolService.jsonFailure(body, ToolFailureText.alternative(status, "browser_page_read 로 작업 결과와 현재 화면을 확인한다"));
    }


    /** 구매 탭 조작 결과를 일반 조작과 같은 도구 응답으로 옮긴다. */
    static Map<String, Object> purchaseResult(BrowserTabRequests requests, McpCaller caller, String tabId, PurchaseActOutcome outcome) {
        String status = String.valueOf(outcome.body().get("status"));
        if ("handed_off".equals(status)) {
            return handOff(requests, caller, tabId, outcome.body().get("done"));
        }
        return outcome.refused() ? McpToolService.jsonFailure(outcome.body(), ToolFailureText.alternative(status,
            "승인한 상품 화면을 다시 읽고 완료한 단계와 다음 조작을 확인한다"))
            : McpToolService.success(JSON.writeValueAsString(outcome.body()));
    }


    static Map<String, Object> handOff(BrowserTabRequests requests, McpCaller caller, String tabId, Object done) {
        boolean requested = requests.handOff(caller.user(), caller.originExecution().id(), tabId);
        return McpToolService.success(JSON.writeValueAsString(Map.of("status", "handed_off", "done", done,
            "message", requested ? "넘기기 카드를 띄웠다. 마지막 단추는 사용자가 직접 누른다." : "마지막 단추는 사용자가 직접 누른다.")));
    }


    /** 고르기 칸이고 꺼지지 않았으며 선택지 가운데 그 이름이 정확히 하나일 때만 받는다. 이름이 맞지 않으면 그 칸의 선택지 이름을 함께 돌려준다. */
    private static Optional<Map<String, Object>> selectRefusal(Map<String, Object> element, String option, int number) {
        if (!"select".equals(element.get("kind")) || Boolean.TRUE.equals(element.get("disabled"))) {
            return refuse("invalid_step", number + "번째 단계는 고르기 칸이 아니거나 꺼진 칸이다. 고르기는 kind 가 select 인 칸에만 한다.");
        }
        List<?> options = element.get("options") instanceof List<?> names ? names : List.of();
        if (options.stream().filter(option::equals).count() == 1) {
            return Optional.empty();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "invalid_step");
        body.put("message", number + "번째 단계의 선택지 이름이 그 칸에 정확히 하나 있지 않다. options 의 이름 하나를 그대로 넣어 다시 부른다.");
        body.put("options", options);
        return Optional.of(body);
    }


    private static boolean typable(Map<String, Object> element) {
        Object kind = element.get("kind");
        if (Boolean.TRUE.equals(element.get("readonly"))) {
            return false;
        }
        return TEXT_KINDS.contains(kind) || "input".equals(kind) && TEXT_INPUTS.contains(element.getOrDefault("input_type", "text"));
    }


    private static Optional<Map<String, Object>> refuse(String status, String message) {
        return Optional.of(Map.of("status", status, "message", message));
    }


    /**
     * 도구가 CDP 예외로 끝났을 때의 결과다. 탭 렌더러가 죽었으면 {@code tab_crashed}, 아니면 {@code unavailable} 이다.
     *
     * @param repeated 탭 렌더러 종료가 연달아 났는가
     */
    static Map<String, Object> cdpFailure(Throwable error, String done, boolean repeated) {
        return CdpFailure.crashed(error) ? crashed(done, false, repeated) : unavailable();
    }


    /**
     * 그 탭의 렌더러가 죽었다(메모리 한도에 걸린 종료가 흔하다). 죽은 탭은 새로 고치기 전까지 명령에 답하지 않으므로 같은 탭을 다시 부르지 않고
     * 새 탭으로 다시 연다.
     *
     * @param filling 조작 중이었는가. 조작이면 채우던 값이 사라졌다고 알린다. 읽기와 누르기는 채운 값이 없을 수 있어 단정하지 않는다
     */
    static Map<String, Object> crashed(String done, boolean filling, boolean repeated) {
        if (repeated) {
            return McpToolService.jsonFailure(
                Map.of("status", "tab_crashed", "message", "화면이 연달아 멈췄다. 「내 브라우저」 의 자원이 모자란 것으로 보인다. " + done + ". "
                    + "같은 주소를 다시 열지 않고 여기서 멈춘다. 사용자에게 브라우저가 잠시 불안정해 하지 못했다고 알린다."),
                ToolFailureText.askUser("tab_crashed"));
        }
        return McpToolService.jsonFailure(
            Map.of("status", "tab_crashed", "message", "화면이 멈췄다(브라우저 메모리 부족 등). " + done + ". "
                + (filling ? "그 화면에 채우던 값은 저장되지 않고 사라졌다" : "그 화면에 저장하지 않은 값이 있었다면 사라졌다") + "."),
            ToolFailureText.alternative("tab_crashed",
                "browser_page_open 으로 같은 주소를 다시 연다. 다시 멈추면 사용자에게 알린다"));
    }


    /** 응답하지 않던 「내 브라우저」 를 다시 켰다는 안내다. 목록과 열기 결과의 {@code browser_restarted} 칸에 넣는다. */
    static final String RESTARTED_NOTICE = "「내 브라우저」 가 응답하지 않아 다시 켰다. 열려 있던 화면은 사라졌고 로그인은 남아 있다. 사용자에게도 이렇게 알린다.";


    /** 탭 번호를 받는 도구가 다시 켠 브라우저를 만났다. 그 탭은 사라졌으므로 하지 않았다. */
    static Map<String, Object> restarted() {
        return McpToolService.jsonFailure(
            Map.of("status", "browser_restarted", "message", RESTARTED_NOTICE + " 그 화면에서 하려던 일은 하지 않았다."),
            ToolFailureText.alternative("browser_restarted", "browser_page_open 으로 필요한 주소를 다시 열고 그 화면에서 이어서 한다"));
    }


    /** 응답하지 않는 「내 브라우저」 를 자원 부족 신호가 쌓여 되살리지 않았다. */
    static Map<String, Object> strained() {
        return McpToolService.jsonFailure(
            Map.of("status", "browser_strained", "message", "「내 브라우저」 의 자원이 부족해 잠시 쓸 수 없다. 아무것도 하지 않았다. "
                + "다른 주소를 열거나 같은 호출을 되풀이하지 않는다. 사용자에게 잠시 뒤 다시 하겠다고 알린다."),
            ToolFailureText.askUser("browser_strained"));
    }


    static Map<String, Object> unavailable() {
        return McpToolService.jsonFailure(
            Map.of("status", "unavailable", "message", "지금 「내 브라우저」 에 닿지 못했다. 했다고 말하지 않고 잠시 뒤 다시 해 보겠다고 알린다."),
            ToolFailureText.alternative("unavailable", "잠시 뒤 한 번 더 부르고, 또 실패하면 사용자에게 알린다"));
    }


    static Map<String, Object> loginInProgress() {
        return McpToolService.jsonFailure(Map.of("status", "login_in_progress", "message", "로그인이 진행 중이다. 끝난 뒤 다시 한다."),
            ToolFailureText.askUser("login_in_progress"));
    }


    static Map<String, Object> readOnly() {
        return McpToolService.jsonFailure(Map.of("status", "read_only_run", "message", "이 실행은 화면을 조작할 수 없다. 필요한 조작은 제안으로 남긴다."),
            ToolFailureText.askUser("read_only_run"));
    }


    static Map<String, Object> startFailure(ErrorCode code) {
        return code == ErrorCode.BROWSER_CAPACITY ? capacity() : unavailable();
    }


    static Map<String, Object> capacity() {
        return McpToolService.jsonFailure(
            Map.of("status", "browser_capacity", "message", "브라우저를 켤 수 없어요. 잠시 뒤 다시 부탁해 주세요"),
            ToolFailureText.askUser("browser_capacity"));
    }


    static Map<String, Object> humanHeld(String done) {
        return McpToolService.jsonFailure(
            Map.of("status", "human_held", "message", "사용자가 「직접 할게요」 로 브라우저를 쓰는 중이다. " + done + "."),
            ToolFailureText.askUser("human_held"));
    }
}
