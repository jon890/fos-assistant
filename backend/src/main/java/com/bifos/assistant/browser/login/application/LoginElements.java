package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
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

    private final BrowserLoginDriver driver;
    private final BrowserHumanHold humans;
    private final BrowserLoginHold loginHold;


    /** 그 탭의 화면 요약이다. 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다. */
    public Optional<LoginScreenDigest> digest(Long userId, String tab) {
        requireNotHeld(userId);
        return driver.onTab(userId, tab, LoginElements::read);
    }


    /**
     * 그 문서({@code origin})의 요소를 누른다. 로그인 잠금이 지키는 탭이 아니거나, 문서가 바뀌었거나, 요소가 가려졌으면 누르지 않고 거짓이다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public boolean press(Long userId, LoginTab tab, double origin, LoginScreenDigest.Element element) {
        requireNotHeld(userId);
        if (!loginHold.guarded(userId).contains(tab.tab())) {
            return false;
        }
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> click(connection, origin, element)).orElse(false);
        }
    }


    /**
     * 같은 글의 단추 모양 요소가 하나뿐일 때 그 요소를 누른다. 기억한 간편 로그인 단추를 다시 누를 때 쓴다. 어긋나면 누르지 않고 거짓이다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public boolean pressLabel(Long userId, LoginTab tab, String name, String label) {
        requireNotHeld(userId);
        if (!loginHold.guarded(userId).contains(tab.tab())) {
            return false;
        }
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> {
                LoginScreenDigest digest = read(connection);
                return button(digest, name, label).map(element -> click(connection, digest.timeOrigin(), element)).orElse(false);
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
        return target.isPresent() && (target.equals(LoginSites.site(digest.host())) || LoginSites.name(target.get()).equals(name));
    }


    private static LoginScreenDigest read(CdpConnection connection) {
        return LoginScreenScript.digest(BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.DIGEST));
    }


    private static boolean click(CdpConnection connection, double origin, LoginScreenDigest.Element element) {
        LoginScreenScript.Located located = LoginScreenScript.located(
            BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.locate(origin, element)));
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
