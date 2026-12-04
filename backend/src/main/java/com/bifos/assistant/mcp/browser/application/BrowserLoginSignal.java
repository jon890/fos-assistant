package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.browser.application.dto.LoginSignal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 읽기, 사진, 화면 조작이 가리킨 탭이 로그인 화면이면 화면 글 대신 줄 정해 둔 결과를 고르고 대화에 로그인 카드를 띄운다
 * (docs/features/browser/in-chat-login/design.md 의 「PR1 에이전트 도구의 로그인 신호」). 모델이 받는 글은 플러그인 넘기기의
 * {@code HUMAN_ACTION_REQUIRED} 와 같은 뜻이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserLoginSignal {

    /** 결과의 {@code status} 다. */
    public static final String STATUS = "login_required";
    private static final String WAIT = "사용자가 카드에서 로그인을 마치면 이어 가라는 메시지가 온다. 그 전에는 이 탭을 다시 읽거나 조작하지 않는다. "
        + "로그인이 필요해 기다린다고만 알리고 끝났다고 말하지 않는다.";
    private final LoginPages pages;
    private final BrowserLoginRequests requests;


    /**
     * 그 탭이 로그인 화면이면 도구 결과다. 아니면 빈 값이다. 저장한 로그인으로 다시 로그인했으면 {@link LoginSignal#RELOGGED} 이고 부르는 쪽이 같은 탭을 다시
     * 읽는다. 그룹이 막은 사이트는 읽기가 실패해 보지 않는다. 읽은 화면은 비밀 칸이 있거나, 글 없는 사진이거나,
     * 계정 로그인 호스트일 때만 판정 식을 돌린다.
     */
    public Optional<LoginSignal> check(McpCaller caller, String tabId, PageRead read) {
        if (read.status() != PageReadStatus.OK || !mayAsk(read)) {
            return Optional.empty();
        }
        if (!pages.asksLogin(caller.user().id(), tabId)) {
            return Optional.empty();
        }
        return Optional.of(raise(caller, tabId));
    }


    /**
     * 방금 연 탭이 로그인 화면이면 읽기와 같은 결과에 그 탭 번호({@code tab_id})를 더해 돌려주고 대화에 로그인 카드를 띄운다. 연 뒤 문서가 열리기를
     * 상한 안에서 기다려 판정한다({@link LoginPages#opensLogin}). 아니면 빈 값이고, 다시 로그인했으면 {@link LoginSignal#RELOGGED} 다.
     */
    public Optional<LoginSignal> opened(McpCaller caller, String tabId) {
        if (!pages.opensLogin(caller.user().id(), tabId)) {
            return Optional.empty();
        }
        LoginSignal signal = raise(caller, tabId);
        if (signal.relogged()) {
            return Optional.of(signal);
        }
        Map<String, String> body = new LinkedHashMap<>(signal.body());
        body.put("tab_id", tabId);
        return Optional.of(new LoginSignal(body, signal.requested()));
    }


    /** 카드를 요청하고 그 결과로 모델에 줄 글을 고른다. */
    private LoginSignal raise(McpCaller caller, String tabId) {
        String status = request(caller, tabId);
        if (status.isEmpty()) {
            // 같은 실행과 탭의 호출이 겹쳐 줄의 유일 제약에 걸렸을 수 있다. 다시 읽으면 앞 호출이 적은 줄을 본다
            status = request(caller, tabId);
        }
        if (BrowserLoginRequests.RELOGGED.equals(status)) {
            return LoginSignal.RELOGGED;
        }
        if (BrowserLoginRequests.REQUESTED.equals(status)) {
            return new LoginSignal(Map.of("status", STATUS, "message",
                "로그인 화면이라 화면 글을 읽지 않았다. 대화에 로그인 카드를 띄웠다. " + WAIT), true);
        }
        String why = BrowserLoginRequests.CLOSED.equals(status) ? "이 실행에서 띄운 로그인 카드가 이미 닫혔는데 아직 로그인 화면이다"
            : BrowserLoginRequests.NO_CONVERSATION.equals(status) ? "카드를 보일 대화가 없는 실행이다" : "로그인 카드를 띄우지 못했다";
        return new LoginSignal(Map.of("status", STATUS, "message",
            "로그인 화면이라 화면 글을 읽지 않았다. " + why + ". 사용자에게 「내 브라우저」에서 로그인해 달라고 알린다."), false);
    }


    /** 카드를 요청한다. 실패하면 빈 글이다. */
    private String request(McpCaller caller, String tabId) {
        try {
            return requests.requestLogin(caller.user(), caller.originExecution().id(), tabId);
        } catch (RuntimeException ex) {
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return "";
        }
    }


    /** 로그인 칸이 있을 수 있는 화면인가. 읽은 요소에 비밀 칸이 있거나, 요소 없이 찍은 사진이거나, 아이디를 먼저 받는 계정 로그인 호스트다. */
    private static boolean mayAsk(PageRead read) {
        return !read.image().isEmpty() || LoginPages.accountLogin(read.site())
            || read.elements().stream().anyMatch(element -> "secret".equals(element.get("reason")));
    }
}
