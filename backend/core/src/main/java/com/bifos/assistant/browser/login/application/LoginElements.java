package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 로그인 탭의 화면 요약을 읽고, 판단이나 사람이 고른 요소를 누른다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」,
 * 「PR8 단계와 카드」). 누르는 것은 로그인 잠금이 지키는 탭에서, 같은 문서의 같은 번호와 이름표인 요소가 그 가운데 좌표의 맨 위 요소일 때뿐이다.
 * 누르는 동안은 로그인 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을 버린다. 화면 글을 로그와 예외 메시지에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Service
@RequiredArgsConstructor
public class LoginElements {

    /** 잘라 낸 그림의 base64 글자 상한이다. 넘으면 그림이 아닌 큰 영역으로 보고 보내지 않는다. */
    static final int MAX_PICTURE = 200_000;

    private final BrowserLoginDriver driver;
    private final BrowserHumanHold humans;
    private final BrowserLoginHold loginHold;
    private final BrowserSiteBlocks sites;


    /** 그 탭의 화면 요약이다. 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다. */
    public Optional<LoginScreenDigest> digest(Long userId, String tab) {
        return digest(userId, tab, List.of());
    }


    /**
     * 조작 도구가 노리는 요소({@code refs}, 읽기 식의 요소 번호)를 꼭 담은 화면 요약이다. 보이는 요소가 많아 고를 때 그 요소가 빠지지 않는다(설계 「PR9 비서
     * 도구 거절」). 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다.
     */
    public Optional<LoginScreenDigest> digest(Long userId, String tab, List<String> refs) {
        requireNotHeld(userId);
        String expression = LoginScreenScript.digest(refs);
        Predicate<String> blocked = sites.forUser(userId);
        return driver.onTab(userId, tab, connection -> LoginScreenScript.read(connection, expression, blocked));
    }


    /**
     * 그 문서({@code doc})의 요소를 누른다. 로그인 잠금이 지키는 탭이 아니거나, 문서가 바뀌었거나, 요소가 가려졌으면 누르지 않고 거짓이다. 같은 등록 도메인의
     * 끼워진 화면 요소는 그 화면 위치를 더한 좌표를 누른다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public boolean press(Long userId, LoginTab tab, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        requireNotHeld(userId);
        if (!loginHold.guarded(userId).contains(tab.tab())) {
            return false;
        }
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> click(connection, doc, element)).orElse(false);
        }
    }


    /**
     * 그 문서({@code origin})의 그림 요소를 잘라 PNG data URL 로 돌려준다. 그림 글자 보안문자를 카드 응답에만 보낼 때 쓴다. 문서가 바뀌었거나, 그림이
     * 아니거나, 화면 넓이의 절반 이상이면 빈 값이다. 그림은 진행 기록과 로그에 두지 않는다(설계 DECISION52).
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public Optional<String> capture(Long userId, String tab, double origin, LoginScreenDigest.Element element) {
        requireNotHeld(userId);
        // 그림 자르기는 최상위 좌표만 다룬다. 끼워진 화면의 그림은 요약에 담지 않는다
        if (element.frame() != 0) {
            return Optional.empty();
        }
        return driver.onTab(userId, tab, connection -> {
            LoginScreenScript.Box box = LoginScreenScript.box(
                BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.box(origin, element)));
            if (!box.small()) {
                return null;
            }
            Map<String, Object> clip = Map.of("x", box.x(), "y", box.y(), "width", box.width(), "height", box.height(), "scale", 1);
            String data = connection.send("Page.captureScreenshot", Map.of("format", "png", "clip", clip, "captureBeyondViewport", false)).join()
                .path("data").asString("");
            return data.isEmpty() || data.length() > MAX_PICTURE ? null : "data:image/png;base64," + data;
        });
    }


    /**
     * 같은 글의 단추 모양 요소가 하나뿐일 때 그 요소를 누른다. 기억한 간편 로그인 단추를 다시 누를 때 쓴다. 누르는 순간의 최상위 화면이 그 사이트(등록
     * 도메인) 아래가 아니면 누르지 않는다. 사람 없이 누르는 간편 로그인 단추의 경계다(스펙 REQ30). 어긋나면 누르지 않고 거짓이다.
     *
     * @param site 로그인 탭의 사이트(등록 도메인)
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public boolean pressLabel(Long userId, LoginTab tab, String site, String name, String label) {
        requireNotHeld(userId);
        if (!loginHold.guarded(userId).contains(tab.tab())) {
            return false;
        }
        Predicate<String> blocked = sites.forUser(userId);
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> {
                LoginScreenDigest digest = LoginScreenScript.read(connection, LoginScreenScript.DIGEST, blocked);
                if (!LoginSites.belongs(digest.host(), site)) {
                    return false;
                }
                return button(digest, name, label).flatMap(element -> digest.docOf(element).map(doc -> click(connection, doc, element))).orElse(false);
            }).orElse(false);
        }
    }


    /**
     * 그 글의 단추 모양 요소다. 링크는 주소가 없거나, 화면과 같은 등록 도메인이거나, 고른 제공자({@code name} 이 이름표인 등록 도메인)로 갈 때만 본다. 사람
     * 없이 누르는 기억한 방식도 이 길로 오기 때문이다. 없거나 둘 이상이면 빈 값이다.
     */
    static Optional<LoginScreenDigest.Element> button(LoginScreenDigest digest, String name, String label) {
        List<LoginScreenDigest.Element> found = digest.elements().stream()
            .filter(element -> (element.button() || (element.link() && linkAllowed(digest, element, name))) && !element.disabled()
                && element.label().equals(label))
            .toList();
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }


    private static boolean linkAllowed(LoginScreenDigest digest, LoginScreenDigest.Element element, String name) {
        if (element.href().isEmpty()) {
            return true;
        }
        Optional<String> target = LoginSites.site(element.href());
        return target.isPresent() && (target.equals(LoginSites.site(digest.hostOf(element))) || LoginSites.name(target.get()).equals(name));
    }


    private static boolean click(CdpConnection connection, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        LoginScreenScript.Located located = LoginScreenScript.locate(connection, doc, element);
        if (!located.ok()) {
            return false;
        }
        for (String type : List.of("mousePressed", "mouseReleased")) {
            connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", located.x(), "y", located.y(), "button", "left", "clickCount", 1)).join();
        }
        return true;
    }


    private void requireNotHeld(Long userId) {
        if (humans.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }
}
