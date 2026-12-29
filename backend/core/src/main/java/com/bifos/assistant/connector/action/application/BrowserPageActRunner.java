package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.PageActBlock;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneActionOutcome;
import com.bifos.assistant.connector.action.application.port.ControlPlaneActionRunner;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사용자가 승인한 「브라우저 화면 조작」 을 승인 트랜잭션 밖에서 한다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 사람만
 * 할 단추 앞에서 멈췄으면 그 탭의 넘기기 카드를 띄우게 결과에 탭을 담는다. 결과 글에 요소 이름과 넣은 글을 넣지 않는다.
 *
 * <p>실패는 까닭마다 오류 코드를 적는다. 사람이 연 대화에서 승인한 결과는 알림 줄과 함께 자동 turn 으로 에이전트에게 돌아가고, 에이전트는 그 코드로
 * 다시 읽을지 사용자에게 물을지 정한다(docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한 카드로 이어 가기」).
 */
@Component
@RequiredArgsConstructor
class BrowserPageActRunner implements ControlPlaneActionRunner {
    /** 승인 카드로 한 화면 조작 단계의 작업 기록 키 앞붙임이다. */
    static final String KEY_PREFIX = ConnectorWorkLogs.BROWSER_CARD_PREFIX;
    /** 시작한 조작이 확인 창에서 멈췄을 때의 안내다. 누르기는 이미 됐을 수 있어 다시 부탁하라고 하지 않는다. */
    private static final String CHECK_UNDER_DIALOG = " 마지막 누르기는 됐을 수 있어요. 바로 다시 하면 두 번 될 수 있으니, 화면을 열어 그 창에 직접 답한 뒤 화면에서 결과를 먼저 확인해 주세요";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final BrowserAgentControl control;
    private final BrowserPageActs acts;
    private final ConnectorSiteOwners owners;
    private final AgentExecutionRepository executions;
    private final RunWorkLogs contexts;
    private final CardBrowserKeys keys;


    @Override
    public String toolName() {
        return ControlPlaneActions.BROWSER_PAGE_ACT;
    }


    @Override
    public boolean outsideTransaction() {
        return true;
    }


    @Override
    public ControlPlaneActionOutcome run(CurrentUser user, Map<String, String> args) {
        return run(user, args, null);
    }


    /** 단계마다 승인 줄의 origin 실행으로 작업 기록을 남긴다. 키는 승인 줄 번호다. 승인 줄이 없으면 실행 없는 사용자 맥락으로 남긴다. */
    @Override
    public ControlPlaneActionOutcome run(CurrentUser user, Map<String, String> args, ConnectorAction action) {
        Optional<ControlPlaneActionOutcome> refused = BrowserTabRunners.refused(control, user);
        if (refused.isPresent()) {
            return refused.get();
        }
        Optional<List<PageStep>> steps = steps(args.get("plan"));
        boolean stop = "true".equals(args.get("stop_at"));
        if (steps.isEmpty() || args.get("screen") == null) {
            return ControlPlaneActionOutcome.failed("할 조작을 읽지 못했어요. 다시 부탁해 주세요");
        }
        List<OwnedSite> sites;
        try {
            sites = owners.sites();
        } catch (RuntimeException ex) {
            return ControlPlaneActionOutcome.failed("플러그인이 맡는 사이트인지 확인하지 못해 하지 않았어요. 잠시 뒤 다시 부탁해 주세요", "unavailable");
        }
        PageActResult result;
        try {
            // 읽은 것이 없는 길이라 조작이 지금 화면을 한 번 읽는다. 지금 화면이 승인한 탭일 때만 한다
            result = acts.actApproved(browserKey(user, action), PageActScreen.unread(args.get("tab_id"), sites), args.get("screen"), steps.get(), stop, log(user, action));
        } catch (ApiException ex) {
            return BrowserTabRunners.held(ex);
        }
        String tab = result.tabId();
        boolean gone = tab != null && args.containsKey("tab_id") && !tab.equals(args.get("tab_id"));
        if (gone) {
            return ControlPlaneActionOutcome.failed("승인할 때의 화면이 사라져 조작을 멈췄어요. 지금 화면에서 다시 준비할게요", "screen_changed");
        }
        int total = steps.get().size();
        // 결과 글은 Control Plane 의 글로 모델 입력과 대화 알림에 들어간다. 사이트가 쓴 창의 글은 넣지 않고 닫았다는 사실만 적는다
        String alerts = result.dialogs().closed().isEmpty() ? "" : ". 사이트가 띄운 알림창은 닫았어요. 결과는 화면에서 확인해 주세요";
        if (result.stoppedByDialog()) {
            Optional<ControlPlaneActionOutcome> stopped = underDialog(result, total, alerts);
            if (stopped.isPresent()) {
                return stopped.get();
            }
        }
        if (result.block() == PageActBlock.CHECKOUT_UNCHECKED) {
            return ControlPlaneActionOutcome.failed("결제 화면인지 지금 확인하지 못해 아무것도 하지 않았어요. 잠시 뒤 다시 부탁해 주세요" + alerts, "unavailable");
        }
        if (result.block() != null) {
            String why = switch (result.block()) {
                case PROTECTED_FORM, HUMAN_ONLY -> "비밀 칸이 있거나 직접 하셔야 하는 화면이라";
                case PAYMENT_SCREEN, CHECKOUT_PAGE, CHECKOUT_UNCHECKED, PURCHASE -> "결제나 구매로 이어지는 화면이라";
                case PAGE_ADDRESS, LINK_ADDRESS -> "화면이나 링크의 주소를 읽지 못해";
                case ELEMENT_MISSING -> "누를 것을 화면에서 찾지 못해";
                case TOO_LARGE -> "한 번에 하기에는 내용이 너무 길어";
                case NOT_ALLOWED -> "대신 할 수 없는 조작이라";
            };
            return ControlPlaneActionOutcome.failed(why + " 아무것도 하지 않았어요. 화면을 열어 직접 해 주세요" + alerts, "act_blocked");
        }
        return switch (result.status()) {
            case DONE -> ControlPlaneActionOutcome.done("조작 " + total + "개를 했어요" + alerts
                + (result.loading() ? ". 누른 뒤 열린 화면이 아직 뜨는 중이라 결과는 화면에서 확인해 주세요" : ""));
            case HANDED_OFF -> ControlPlaneActionOutcome.handedOff((total > 0 ? "조작 " + total + "개를 했어요. " : "")
                + "마지막 단추는 직접 눌러 주세요" + alerts, tab);
            case SCREEN_CHANGED, PAGE_CHANGED -> ControlPlaneActionOutcome.failed("화면이 승인하실 때와 달라져 아무것도 하지 않았어요. 다시 부탁해 주시면 지금 화면으로 다시 여쭐게요" + alerts,
                "screen_changed");
            case PAGE_WAITING -> ControlPlaneActionOutcome.failed("앞에서 보낸 요청에 사이트가 아직 답하지 않아 이번 조작은 하지 않았어요. 앞 요청이 됐는지 화면에서 확인한 뒤 다시 부탁해 주세요"
                + alerts, "page_waiting");
            case COVERED -> result.done() == 0
                ? ControlPlaneActionOutcome.failed("팝업 같은 것이 단추를 덮고 있어 아무것도 하지 않았어요. 덮은 것을 닫은 뒤 다시 부탁해 주세요" + alerts, "covered")
                : ControlPlaneActionOutcome.done("조작 " + result.done() + "개를 한 뒤 팝업 같은 것이 다음 단추를 덮어 남은 " + (total - result.done())
                    + "개는 멈췄어요. 이어서 하려면 다시 부탁해 주세요" + alerts);
            case STOPPED -> ControlPlaneActionOutcome.done("조작 " + result.done() + "개를 한 뒤 화면이 바뀌어 남은 " + (total - result.done())
                + "개는 멈췄어요. 이어서 하려면 다시 부탁해 주세요" + alerts);
            case EDITOR_CLEARED -> ControlPlaneActionOutcome.failed("조작 " + result.done() + "개를 한 뒤 문단을 나눠 넣는 사이 칸의 글이 비어 남은 글을 넣지 않았어요. "
                + "그 칸이 글을 보냈을 수 있으니 화면을 확인해 주세요" + alerts, "editor_cleared");
            case TAKEN_BEFORE, TAKEN_OVER -> ControlPlaneActionOutcome.failed("직접 하시겠다고 해서 조작 " + result.done() + "개까지 하고 멈췄어요" + alerts, "taken_over");
            case BROWSER_STOPPED -> ControlPlaneActionOutcome.failed("브라우저가 꺼져 있어 하지 않았어요", "browser_stopped");
            case UNKNOWN_TAB -> ControlPlaneActionOutcome.failed("탭이 없어졌거나 다른 작업이 쓰는 중이라 하지 않았어요", "unknown_tab");
            case NON_PUBLIC_ADDRESS -> ControlPlaneActionOutcome.failed("공개 웹이 아닌 주소라 하지 않았어요", "non_public_address");
            // 승인 카드로는 파일을 올리지 않는다
            case FILE_TYPE_REFUSED, FILE_COUNT_REFUSED, NO_FILE_CHOOSER, FILE_NOT_SENT -> ControlPlaneActionOutcome.failed("화면에 파일을 넣지 못했어요" + alerts,
                "file_refused");
            case NOT_LOGGED -> ControlPlaneActionOutcome.failed((result.done() > 0 ? "조작 " + result.done() + "개를 한 뒤 " : "")
                + "작업 기록을 남기지 못해 남은 조작을 하지 않았어요. 잠시 뒤 다시 부탁해 주세요", "work_log_unavailable");
        };
    }


    /**
     * 사이트의 확인 창이 남은 결과다. 시작하지 않은 조작만 다시 부탁하게 하고, 시작한 조작은 한 단계 수를 적어 결과부터 확인하게 한다. 창과 상관없는 까닭으로
     * 멈췄으면 비어 있고, 그 까닭의 글을 그대로 쓴다.
     */
    private static Optional<ControlPlaneActionOutcome> underDialog(PageActResult result, int total, String alerts) {
        return Optional.ofNullable(switch (result.status()) {
            case SCREEN_CHANGED, PAGE_CHANGED, PAGE_WAITING -> ControlPlaneActionOutcome.failed(
                "사이트가 확인 창을 띄워 두어 아무것도 하지 않았어요. 화면을 열어 그 창에 직접 답한 뒤 다시 부탁해 주세요" + alerts, "dialog_open");
            case STOPPED -> ControlPlaneActionOutcome.done(
                "조작 " + total + "개 가운데 " + result.done() + "개를 마친 뒤 사이트가 확인 창을 띄워 멈췄어요." + CHECK_UNDER_DIALOG + alerts);
            case DONE -> ControlPlaneActionOutcome.done("조작 " + total + "개를 했고 사이트가 확인 창을 띄웠어요." + CHECK_UNDER_DIALOG + alerts);
            default -> null;
        });
    }


    /** 승인 줄이 없으면 어느 일의 것도 아닌 열쇠다. */
    private BrowserKey browserKey(CurrentUser user, ConnectorAction action) {
        return action == null ? new BrowserKey(user.id(), BrowserTurnKeys.action(UUID.randomUUID())) : keys.of(action);
    }


    private PageActLog log(CurrentUser user, ConnectorAction action) {
        if (action == null) {
            return new PageActLog(new WorkLogContext(user.id(), null, null, null, null), KEY_PREFIX + UUID.randomUUID());
        }
        WorkLogContext context = action.originExecutionId() == null ? null
            : executions.findById(action.originExecutionId()).map(contexts::of).orElse(null);
        return new PageActLog(context != null ? context : new WorkLogContext(user.id(), action.agentId(), null, null, null),
            KEY_PREFIX + action.publicId());
    }


    /** 실행 칸의 단계 하나다. {@code action} 이 {@code click}, {@code type}, {@code select} 가 아니면 {@code null} 이다. */
    private static PageStep step(JsonNode row, String ref) {
        return switch (row.path("action").asString("")) {
            case "select" -> PageStep.select(ref, row.path("option").asString(""));
            case "type" -> PageStep.type(ref, row.path("text").asString(""));
            case "click" -> PageStep.click(ref);
            default -> null;
        };
    }


    /** 실행 칸의 단계 목록이다. 모양이 틀리면 비어 있다. */
    static Optional<List<PageStep>> steps(String plan) {
        if (plan == null) {
            return Optional.empty();
        }
        try {
            List<PageStep> steps = new ArrayList<>();
            for (JsonNode row : JSON.readTree(plan)) {
                String ref = row.path("ref").asString("");
                if (ref.isEmpty()) {
                    return Optional.empty();
                }
                PageStep step = step(row, ref);
                if (step == null) {
                    return Optional.empty();
                }
                steps.add(step);
            }
            return Optional.of(steps);
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }
}
