package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.DialogAnswerStatus;
import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.service.BrowserDialogAnswers;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.support.DialogAnswerReplies;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 비서가 고른 답을 사이트가 띄운 창에 전하기 전의 경계다(docs/features/browser/assistant-login/design.md 의 「확인 창」).
 *
 * <p>구매를 맡긴 일, 그 일이 쓰던 탭, 마지막에 결제나 인증 화면으로 읽은 탭, 읽은 뒤 주소가 바뀐 탭의 창은 답을 보내기 전에 사람 몫으로 거절한다. 창의 글을 낱말로 판단하지 않는다. 브라우저
 * 사용 허락과 차례는 다른 화면 도구처럼 부르는 쪽이 먼저 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserDialogAnswers {
    private final BrowserTabControl tabs;
    private final BrowserPurchaseGrant purchase;
    private final BrowserOwnedSites ownedSites;
    private final BrowserDialogAnswers answers;


    /**
     * 결과에 번호를 담아 비서가 답하게 해도 되는 창인가. 지금 화면의 탭과 창이 뜬 탭을 모두 본다. 확인하지 못하면 사람이 답할 창으로 둔다. 읽은 뒤 바뀔 수 있어
     * {@link #answer} 가 답하기 직전에 다시 본다.
     */
    public boolean answerable(McpCaller caller, PageDialog open) {
        try {
            Optional<BrowserWindow> current = tabs.current(caller.browserKey());
            return open.number() != null && current.isPresent() && !humanOnly(caller, current.get().id(), current.get().url(), open)
                && (open.tabId().equals(current.get().id()) || !humanOnly(caller, open.tabId(), url(caller, open.tabId()), open));
        } catch (RuntimeException ex) {
            log.warn("답할 수 있는 창인지 확인하지 못했다 executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 답한 결과의 도구 답이다. 사람이 가져갔거나 브라우저가 꺼진 결과는 조작과 같은 안내를 쓰므로 부르는 쪽이 먼저 답한다. */
    public static Map<String, Object> reply(McpBrowserTabDefinitions resources, DialogAnswered answered) {
        return DialogAnswerReplies.reply(resources, answered);
    }


    /**
     * @param number 비서가 읽은 창의 번호
     * @param text {@code prompt} 에 넣을 글. 없으면 null 이다
     */
    public DialogAnswered answer(McpCaller caller, long number, boolean accept, String text, PageActLog actLog) {
        Optional<BrowserWindow> current = tabs.current(caller.browserKey());
        if (current.isEmpty()) {
            return DialogAnswered.refused(DialogAnswerStatus.BROWSER_STOPPED, accept);
        }
        if (purchase.dialogHumanOnly(caller, current.get().id(), current.get().url())) {
            return DialogAnswered.refused(DialogAnswerStatus.HUMAN_ONLY, accept);
        }
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return DialogAnswered.refused(DialogAnswerStatus.NOT_ALLOWED, accept);
        }
        // 번호만으로는 어느 탭의 창인지 모른다. 다시 읽어 그 창이 아직 화면을 막고 있는지와 뜬 탭을 함께 본다
        ScreenRead screen = tabs.read(caller.browserKey(), null, sites.get());
        purchase.guard(caller, screen);
        PageDialog open = screen.dialogs().open();
        DialogAnswerStatus refusal = refusal(screen, open, number);
        if (refusal != null) {
            return DialogAnswered.refused(refusal, accept).with(screen.dialogs());
        }
        // 읽는 사이 지금 화면이 바뀌었거나 창이 다른 탭에 떴을 수 있다. 두 탭을 모두 본다
        if (Stream.of(screen.tabId(), open.tabId()).distinct().anyMatch(tab -> humanOnly(caller, tab, url(caller, tab), open))) {
            return DialogAnswered.refused(DialogAnswerStatus.HUMAN_ONLY, accept);
        }
        return answers.answer(caller.browserKey(), screen.tabId(), open, accept, text, sites.get(), actLog);
    }


    /**
     * 구매, 결제, 인증과 이어진 탭이거나 읽은 뒤 주소가 바뀐 탭인가. 창이 뜬 탭의 주소는 창이 뜬 순간의 문서로 본다. 주소를 열다 떠나기 확인에 멈추면 탭 목록에는 아직 열리지
     * 않은 새 주소가 있어서다. 그 주소를 모르는 앞 이미지면 탭 목록의 것으로 본다.
     */
    private boolean humanOnly(McpCaller caller, String tab, String url, PageDialog open) {
        String document = tab.equals(open.tabId()) && open.pageUrl() != null ? open.pageUrl() : url;
        return purchase.dialogHumanOnly(caller, tab, url) || purchase.movedSinceRead(caller, tab, document);
    }


    private static DialogAnswerStatus refusal(ScreenRead screen, PageDialog open, long number) {
        PageReadStatus status = screen.read().status();
        if (status == PageReadStatus.BROWSER_STOPPED) {
            return DialogAnswerStatus.BROWSER_STOPPED;
        }
        boolean hidden = status == PageReadStatus.DIALOG_OPEN && open != null && open.number() == null;
        if (screen.connectorId() != null || status == PageReadStatus.UNKNOWN_TAB || status == PageReadStatus.NON_PUBLIC_ADDRESS || hidden) {
            return DialogAnswerStatus.NOT_ALLOWED;
        }
        // 방금 닫은 알림창의 글을 비서가 보지 못했으면 그 글까지 읽고 다시 고르게 한다
        return status != PageReadStatus.DIALOG_OPEN || open == null || open.number() != number || !screen.dialogs().closed().isEmpty()
            ? DialogAnswerStatus.CHANGED : null;
    }


    private String url(McpCaller caller, String tabId) {
        return tabs.list(caller.browserKey(), caller.browserTabScope()).tabs().stream().filter(tab -> tab.id().equals(tabId)).findFirst()
            .map(BrowserWindow::url).orElse("");
    }
}
