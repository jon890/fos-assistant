package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserGrantOwners;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.runcard.application.BrowserRunTabs;
import com.bifos.assistant.browser.runcard.application.port.BrowserRunOrigins;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserGrant;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.application.dto.GatewayTarget;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 브라우저 중계의 판정이다. 접근 표식에서 주인을 찾아 그 브라우저를 켜 둔다. 중계의 HTTP 와 WebSocket 은 이 서비스만 부른다.
 *
 * <p>판정 순서는 {@code docs/features/browser/user-browser/flow.md} 의 「받는 것」 이다. 표식은 열 때마다 표에서 주인을 다시 읽는다. 거절한 까닭은
 * 종류만 로그에 남기고 표식과 서명은 싣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserGateway {

    private final BrowserGatewayTokens tokens;
    private final BrowserGrantOwners owners;
    private final UserAccessPolicy access;
    private final UserBrowserService browsers;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    private final BrowserHumanHold holds;
    private final BrowserOwnership ownership;
    private final BrowserKeptTabs keptTabs;
    private final BrowserRunOrigins runOrigins;
    private final BrowserRunTabs runTabs;
    private final BrowserLoginHold loginHold;
    private final BrowserStartupCookies startupCookies;
    private final BrowserCurrentScreen screens;
    private final UserBrowserRevival revival;


    /**
     * 표식을 확인하고 주인의 브라우저를 켠 뒤 활동을 기록한다.
     *
     * @throws ApiException 중계나 기능이 꺼졌으면 {@code BROWSER_DISABLED}, 표식이 틀렸거나 주인이 없거나 허용 목록에서 꺼졌으면
     * {@code BROWSER_NOT_FOUND}, 사람이 브라우저를 쥐고 있으면 브라우저를 켜지 않고 {@code BROWSER_HUMAN_HELD}, Control Plane 이 로그인 칸에
     * 넣는 중이면 {@code BROWSER_LOGIN_BUSY}. 켜기의 실패는 {@link UserBrowserRevival#ensureUsable} 의 것을 그대로 던진다
     */
    public GatewayTarget open(String token) {
        if (!tokens.enabled() || !browsers.enabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "browser gateway is disabled");
        }
        BrowserGrant grant = tokens.verify(token).orElseThrow(() -> reject("malformed"));
        Optional<Long> owner = grant.kind() == BrowserGrant.Kind.BINDING ? owners.bindingOwner(grant.id()) : Optional.of(grant.id());
        Long userId = owner.orElseThrow(() -> reject("owner_missing"));
        if (!access.allowed(userId)) {
            throw reject("revoked");
        }
        // 사람이 쥔 동안 에이전트는 브라우저에 아무것도 하지 못한다(ADR-20261116 / browser-lock)
        boolean check = grant.kind() == BrowserGrant.Kind.CALL;
        if (humanBlocks(userId, check)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        // Control Plane 이 로그인 칸에 넣는 동안 플러그인은 그 브라우저에 닿지 않는다(in-chat-login 설계 DECISION5)
        if (loginHold.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "user browser is logging in");
        }
        BrowserEndpoint endpoint = revival.ensureUsable(userId, BrowserUse.AUTOMATION).endpoint();
        agentTabs.awaitInputs(endpoint.browserId());
        if (humanBlocks(userId, check) || loginHold.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser owner changed");
        }
        browsers.touch(userId);
        return new GatewayTarget(userId, endpoint.browserId(), endpoint.cdp(), check);
    }


    /**
     * 사람 차지가 그 표식의 중계를 막는가. 가져오기는 모든 표식을 막는다. 넘기기 카드의 사람 차지는 바인딩 표식(비서의 플러그인 호출)만 막고 Control Plane 의
     * 연결 확인이 쓰는 호출 표식은 지나게 한다. 로그인 카드의 「다 했어요」 가 카드를 닫기 전에 그 확인을 돌린다(browser-lock 설계 「중계와 비서 도구의 거절」).
     */
    private boolean humanBlocks(Long userId, boolean check) {
        return check ? ownership.taken(userId) : ownership.human(userId);
    }


    /** {@link #open(String)} 을 지난 표식의 WebSocket 중계 주소 앞부분이다. 중계가 꺼졌으면 비어 있다. */
    public Optional<String> relayBase(String token) {
        return tokens.relayBase(token);
    }


    /** 중계 연결이 열려 있는 동안 쥐는 핸들이다. 쥐고 있는 동안 자동 중지하지 않는다. WebSocket 이 쓴다. */
    public BrowserUsageHandle hold(GatewayTarget target) {
        return usage.open(target.browserId());
    }


    /**
     * 중계 연결이 그 탭에 붙어 있는 동안 에이전트가 그 탭을 쥔다. 브라우저 수준 연결({@code browser})은 탭을 쥐지 않아 아무것도 하지 않는
     * 핸들이다. 탭을 쥐면 그 플러그인 호출의 루트 실행을 찾아 브라우저 카드의 탭으로 적는다(chat-service-connection 설계의 「PR5 브라우저 카드」).
     */
    public BrowserUsageHandle holdTab(GatewayTarget target, String kind, String targetId) {
        if (!"page".equals(kind)) {
            return () -> {
            };
        }
        BrowserUsageHandle tab = agentTabs.hold(target.browserId(), targetId);
        try {
            if (humanBlocks(target.userId(), target.check()) || loginHold.held(target.userId())) {
                throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser tab claim changed");
            }
            recordRunTab(target, targetId);
            return tab;
        } catch (RuntimeException ex) {
            tab.close();
            throw ex;
        }
    }


    /** 루트를 찾지 못하면 적지 않는다. 틀린 답에 그림을 붙이지 않는 쪽이다. */
    private void recordRunTab(GatewayTarget target, String targetId) {
        try {
            runOrigins.root(target.userId()).ifPresent(root -> runTabs.record(root, target.browserId(), targetId, null));
        } catch (RuntimeException ex) {
            log.debug("browser run origin lookup failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 열린 중계 연결을 사람 잠금에 등록한다. 사람이 넘겨받으면 {@code close} 가 불린다. 등록한 뒤 이미 잠겼으면 바로 부른다. 판정과 등록
     * 사이에 회수가 끼어도 연결이 남지 않게 한다.
     */
    public BrowserUsageHandle watchHuman(GatewayTarget target, Runnable close) {
        BrowserUsageHandle handle = holds.watch(target.browserId(), close);
        if (humanBlocks(target.userId(), target.check())) {
            handle.close();
            close.run();
        }
        return handle;
    }


    /** 중계 연결을 로그인 잠금에 등록한다. 로그인 중이거나 브라우저에 쿠키 삭제가 남았으면 바로 닫는다. */
    public BrowserUsageHandle watchLogin(GatewayTarget target, Runnable close) {
        return loginHold.exclusive(target.userId(), () -> {
            boolean pending = startupCookies.pending(target.userId());
            BrowserUsageHandle handle = loginHold.watch(target.browserId(), close);
            if (pending || loginHold.held(target.userId())) {
                handle.close();
                close.run();
            }
            return handle;
        });
    }


    /** 중계로 그 탭을 만들었다. 연결이 붙기 전에도 에이전트가 쥔 탭으로 둔다. 사람이 쥐고 있으면 두지 않는다. */
    public void created(GatewayTarget target, String targetId) {
        // 판정을 지난 뒤 사람이 넘겨받았으면 그 탭은 사람의 것이다. 회수가 지운 쥔 탭 기록을 다시 적지 않는다
        if (humanBlocks(target.userId(), target.check())) {
            return;
        }
        agentTabs.created(target.browserId(), targetId);
        screens.pluginWindow(target.browserId(), targetId, () -> agentTabs.held(target.browserId(), targetId), () -> keeps(target, targetId));
    }


    /**
     * 그 탭을 닫지 말아야 하는가. 열린 넘기기 카드나 살아 있는 이어 가기 표식이 가리키는 탭과 로그인 카드의 로그인 탭이다(browser-cowork spec REQ9, REQ11).
     * 판정하지 못하면 닫지 않는 쪽으로 답한다. 남은 탭은 브라우저가 꺼질 때 사라진다.
     */
    public boolean keeps(GatewayTarget target, String tab) {
        if (loginHold.guarded(target.userId()).contains(tab)) {
            return true;
        }
        try {
            return browsers.get(target.userId())
                .map(browser -> browser.screenSince() == null || keptTabs.kept(target.userId(), tab, browser.screenSince()))
                .orElse(true);
        } catch (RuntimeException ex) {
            log.warn("browser kept tab check failed kind={}", ex.getClass().getSimpleName());
            return true;
        }
    }


    /** 중계 연결이 이만큼 아무것도 주고받지 않으면 닫는다. 반쯤 끊긴 연결이 {@link #hold} 의 핸들을 계속 쥐지 않게 한다. */
    public Duration idleTimeout() {
        return browsers.idleTimeout();
    }


    /** 중계로 메시지가 오갔다. 1분에 한 번까지 활동을 기록한다. */
    public void touch(GatewayTarget target) {
        browsers.touch(target.userId());
    }


    private static ApiException reject(String reason) {
        log.info("browser gateway rejected reason={}", reason);
        return new ApiException(ErrorCode.BROWSER_NOT_FOUND, "no user browser");
    }
}
