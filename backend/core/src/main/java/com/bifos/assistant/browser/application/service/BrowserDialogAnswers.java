package com.bifos.assistant.browser.application.service;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.DialogAnswerStatus;
import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Answered;
import com.bifos.assistant.browser.domain.BrowserScreenLink.DialogAnswer;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 사이트가 띄운 창에 고른 답을 한 번 전한다(docs/features/browser/assistant-login/design.md 의 「확인 창」).
 *
 * <p>누르기처럼 사람이 쥔 브라우저에는 보내지 않고, 보내기 전에 작업 기록을 남기며, 사람이 가져가면 그 번호로 멈춤을 보낸다. 구매와 이어진 창인지는 부르는 쪽이 먼저
 * 본다. 작업 기록과 로그에 창의 글과 넣은 글을 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserDialogAnswers {
    /** 브라우저 서비스가 받는 글의 상한이다. */
    private static final int TEXT_MAX = 500;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTabControl tabs;
    private final BrowserScreenLink service;
    private final BrowserAgentTabs agentTabs;
    private final BrowserHumanStops stops;
    private final BrowserOwnership owners;
    private final BrowserUsage usage;
    private final UserBrowserService browsers;
    private final WorkLogWriter workLogs;
    private final WorkLogResults workLogResults;
    private final BackgroundTasks background;


    /**
     * @param tabId 방금 읽은 지금 화면의 탭
     * @param dialog 그 읽기가 알려 준 번호 있는 창
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public DialogAnswered answer(BrowserKey browserKey, String tabId, PageDialog dialog, boolean accept, String text, List<OwnedSite> ownedSites,
        PageActLog actLog) {
        if (owners.human(browserKey.userId())) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        boolean missing = accept && text == null && "prompt".equals(dialog.kind());
        if (missing || text != null && (!accept || text.length() > TEXT_MAX)) {
            // 서비스가 받지 않을 글이거나, 글을 받는 창에 비서가 모르는 사이트의 기본값이 들어갈 답이다. 보내고 나면 답이 전해졌는지 모르는 결과와 섞인다
            return DialogAnswered.refused(DialogAnswerStatus.INVALID_TEXT, accept);
        }
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return DialogAnswered.refused(DialogAnswerStatus.BROWSER_STOPPED, accept);
        }
        RunningBrowser browser = running.get();
        // 판정 목록은 창을 쥐기 전에 만든다. 쥔 뒤에는 이 답의 창도 보호 대상에 들어간다
        Optional<BrowserScreenLink.Rules> rules = tabs.rules(browserKey, browser, null, ownedSites).map(BrowserScreenLink.Rules::closingAlerts);
        if (rules.isEmpty()) {
            return DialogAnswered.refused(DialogAnswerStatus.NOT_ALLOWED, accept);
        }
        Long line;
        try {
            line = logBefore(actLog, dialog.kind(), accept);
        } catch (RuntimeException ex) {
            log.warn("browser dialog answer was not logged kind={}", ex.getClass().getSimpleName());
            return DialogAnswered.refused(DialogAnswerStatus.NOT_LOGGED, accept);
        }
        DialogAnswer answer = new DialogAnswer(UUID.randomUUID().toString(), tabId, dialog.number(), accept, text);
        DialogAnswerStatus status = status(send(browserKey, browser, dialog.tabId(), answer, rules.get()));
        settle(line, status);
        browsers.touch(browserKey.userId());
        boolean sent = status == DialogAnswerStatus.ANSWERED || status == DialogAnswerStatus.UNKNOWN;
        return new DialogAnswered(status, sent ? dialog : null, accept, BrowserScreenLink.PageDialogs.NONE);
    }


    /** 창이 뜬 탭을 에이전트가 쥔 창으로 두고 한 번 보낸다. 사람이 그 전에 가져갔으면 보내지 않는다. */
    private BrowserScreenLink.Reply<Answered> send(BrowserKey browserKey, RunningBrowser browser, String askingTab, DialogAnswer answer,
        BrowserScreenLink.Rules rules) {
        Long browserId = browser.browser().id();
        BrowserScreenLink.Target target = tabs.acting(browserKey, browser.target());
        AtomicBoolean taken = new AtomicBoolean();
        try (BrowserUsageHandle used = usage.open(browserId);
            BrowserUsageHandle held = agentTabs.hold(browserId, askingTab);
            BrowserUsageHandle watched = stops.watch(browserId, () -> {
                if (taken.compareAndSet(false, true)) {
                    background.start("browser-dialog-stop", () -> stop(target, answer.actId()));
                }
            })) {
            if (taken.get() || owners.human(browserKey.userId())) {
                return new BrowserScreenLink.Refused<>(BrowserScreenLink.TAKEN, "", "", "");
            }
            return service.answer(target, answer, rules);
        }
    }


    private void stop(BrowserScreenLink.Target target, String actId) {
        try {
            if (!(service.stop(target, actId) instanceof BrowserScreenLink.Done<Void>)) {
                log.warn("browser dialog answer stop was not delivered");
            }
        } catch (RuntimeException ex) {
            log.warn("browser dialog answer stop failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 보내지 않은 것이 확실한 거절만 까닭으로 옮긴다. 그 밖의 실패는 답이 전해졌을 수 있다. */
    private static DialogAnswerStatus status(BrowserScreenLink.Reply<Answered> reply) {
        return switch (reply) {
            case BrowserScreenLink.Unreachable<Answered> unreachable -> DialogAnswerStatus.UNKNOWN;
            case BrowserScreenLink.Refused<Answered> refused -> switch (refused.code()) {
                case "dialog_changed", "page_changed" -> DialogAnswerStatus.CHANGED;
                case "dialog_watched" -> DialogAnswerStatus.WATCHED;
                case "blocked_site", "owned_site", "tab_in_use" -> DialogAnswerStatus.NOT_ALLOWED;
                case BrowserScreenLink.TAKEN -> DialogAnswerStatus.TAKEN;
                default -> DialogAnswerStatus.UNKNOWN;
            };
            case BrowserScreenLink.Done<Answered> done -> done.value().stopped() == null ? DialogAnswerStatus.ANSWERED
                : BrowserScreenLink.TAKEN.equals(done.value().stopped()) ? DialogAnswerStatus.TAKEN : DialogAnswerStatus.UNKNOWN;
        };
    }


    private Long logBefore(PageActLog actLog, String kind, boolean accept) {
        String raw = JSON.writeValueAsString(Map.of("action", "dialog", "label", kind, "option", accept ? "확인" : "취소"));
        return workLogs.record(new WorkLogEntry(actLog.context(), WorkLogKind.BROWSER, "내 브라우저", "내 브라우저에서 확인 창에 답했다",
            actLog.keyPrefix() + ":0", ToolDetailRedactor.redactArguments(raw))).id();
    }


    /** 결과 채우기가 실패해도 이미 전한 답을 실패로 바꾸지 않는다. 줄은 확인 중으로 남는다. */
    private void settle(Long line, DialogAnswerStatus status) {
        try {
            workLogResults.settle(line, switch (status) {
                case ANSWERED -> WorkLogResult.DONE;
                case UNKNOWN -> WorkLogResult.UNKNOWN;
                default -> WorkLogResult.FAILED;
            });
        } catch (RuntimeException ex) {
            log.warn("browser dialog answer log was not settled workLogId={} kind={}", line, ex.getClass().getSimpleName());
        }
    }
}
