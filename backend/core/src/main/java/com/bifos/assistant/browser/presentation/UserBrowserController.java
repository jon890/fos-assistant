package com.bifos.assistant.browser.presentation;

import com.bifos.assistant.browser.application.dto.ScreenCard;
import com.bifos.assistant.browser.application.port.BrowserScreenCards;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.UserBrowserLogout;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.UUID;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.presentation.UserBrowserDtos.AgentControlRequest;
import com.bifos.assistant.browser.presentation.UserBrowserDtos.AgentControlView;
import com.bifos.assistant.browser.presentation.UserBrowserDtos.BrowserView;
import com.bifos.assistant.browser.presentation.UserBrowserDtos.ScreenInputRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.web.SseShutdown;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 사람이 웹에서 쓰는 내 브라우저 경로다. 계약은 {@code docs/features/browser/user-browser/flow.md} 의 「API(사용자 브라우저)」 가 갖는다.
 *
 * <p>주인은 웹 토큰의 사용자다. 요청으로 사용자나 브라우저를 받지 않는다. 화면은 사람에게 할 일을 부탁한 열린 카드로만 연다.
 */
@RestController
@RequestMapping("/api/v1/browser")
@RequiredArgsConstructor
public class UserBrowserController {
    private final UserBrowserService browsers;
    private final UserBrowserLogout logout;
    private final CurrentUserProvider currentUser;
    private final BrowserAgentControl agentControl;
    private final SseShutdown sseShutdown;
    private final UserBrowserRevival revival;
    private final BrowserOwnership owners;
    private final BrowserScreenCards cards;


    /** 기능이 꺼져 있어도 200 이다. 화면이 「준비 중」 을 그릴 수 있게 한다. */
    @GetMapping
    public BrowserView get() {
        CurrentUser user = currentUser.require();
        return browsers.enabled() ? view(user) : BrowserView.disabled();
    }


    /**
     * 에이전트가 내 브라우저를 쓰게 하는 스위치를 바꾼다. 끄기는 늘 된다. 관리자가 꺼 두었는데 켜면
     * {@code BROWSER_AGENT_CONTROL_OFF} 다.
     */
    @PutMapping("/agent-control")
    public BrowserView agentControl(@RequestBody(required = false) AgentControlRequest body) {
        CurrentUser user = currentUser.require();
        requireEnabled();
        agentControl.setUser(user, Optional.ofNullable(body).orElse(new AgentControlRequest(null)).required());
        return view(user);
    }


    /** 「모든 사이트에서 로그아웃」 이다. 결제 중이면 {@code BROWSER_APPROVAL_RUNNING} 이다. */
    @DeleteMapping
    public ResponseEntity<Void> delete() {
        Long userId = currentUser.require().id();
        requireEnabled();
        logout.logOut(userId);
        return ResponseEntity.noContent().build();
    }


    /**
     * 카드가 넘긴 화면을 연다. 지금 탭에 붙어 SSE 를 연다. 새로 켜지 않는다.
     *
     * @param handoffId 화면을 넘긴 카드의 번호. 남의 카드이거나 닫힌 카드이거나 카드를 띄운 뒤 브라우저가 꺼졌으면 {@code BROWSER_SCREEN_CLOSED} 다
     * @param reconnect 열어 둔 화면의 연결이 끊겨 웹이 스스로 다시 잇는 요청이다. 사람이 연 것이 아니므로 사람 활동으로 세지 않는다
     */
    @GetMapping(path = "/screen", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter screen(@RequestParam UUID handoffId, @RequestParam(defaultValue = "false") boolean reconnect) {
        Long userId = currentUser.require().id();
        requireEnabled();
        BrowserKey browserKey = screenOf(userId, handoffId);
        BrowserEndpoint endpoint = revival.ensureUsable(browserKey, BrowserUse.HUMAN_SCREEN).endpoint();
        // 확인하는 사이 카드가 닫혔거나 브라우저를 껐다 켰으면 다른 화면을 보이지 않는다
        screenOf(userId, handoffId);
        BrowserScreenStream stream = new BrowserScreenStream();
        if (!reconnect) {
            owners.screenOpened(browserKey);
        }
        browsers.openScreen(browserKey, handoffId, endpoint, stream);
        return sseShutdown.register(stream.emitter());
    }


    /** 요청자가 그 카드로 연 화면에 입력 하나를 보낸다. 입력마다 카드가 아직 열려 있는지 다시 본다. 본문은 직접 읽어 값이 오류 응답과 로그에 실리지 않게 한다. */
    @PostMapping("/screen/input")
    public ResponseEntity<Void> input(@RequestParam UUID handoffId, @RequestBody(required = false) String body) {
        Long userId = currentUser.require().id();
        requireEnabled();
        var input = ScreenInputRequest.parse(body);
        screenOf(userId, handoffId);
        browsers.screenInput(userId, handoffId, input);
        return ResponseEntity.noContent().build();
    }


    /** 카드가 넘긴 화면이 아직 있는 브라우저다. */
    private BrowserKey screenOf(Long userId, UUID handoffId) {
        return cards.find(userId, handoffId)
            .filter(card -> browsers.get(card.browserKey()).filter(browser -> browser.runningSince(card.openedAt())).isPresent())
            .map(ScreenCard::browserKey)
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_SCREEN_CLOSED, "this card has no open browser screen"));
    }


    private BrowserView view(CurrentUser user) {
        return BrowserView.of(browsers.used(user.id()), browsers.idleTimeout(),
            new AgentControlView(agentControl.userEnabled(user.id()), agentControl.adminAllowed(user.groupId())));
    }


    private void requireEnabled() {
        if (!browsers.enabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "user browser is disabled");
        }
    }
}
