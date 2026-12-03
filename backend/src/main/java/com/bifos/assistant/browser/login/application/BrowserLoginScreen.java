package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.browser.login.domain.ProviderButton;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 진행 기록이 지키는 로그인 탭의 승인 화면을 승인 읽기 식으로 읽고, 사람이 카드에서 고른 승인 패널 단추를 누른다(docs/features/browser/in-chat-login/design.md
 * 의 「PR6 승인 화면 읽기」, 「PR6 카드 단추와 누르기」, 설계 DECISION23, DECISION24). 진행 기록의 단계가 {@code SETTLED} 일 때만 부른다. 저절로
 * 누르는 길은 없다. 읽은 글을 로그와 예외 메시지에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Service
@RequiredArgsConstructor
public class BrowserLoginScreen {

    private final BrowserLoginDriver driver;
    private final BrowserHumanHold humans;
    private final BrowserLoginHold loginHold;


    /** 그 탭의 승인 화면을 읽는다. 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다. */
    public Optional<ApprovalScreen> read(Long userId, String tab) {
        requireNotHeld(userId);
        return driver.onTab(userId, tab, connection -> LoginScreenScript.parse(
            BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.APPROVAL)));
    }


    /**
     * 카드가 보인 문서({@code origin})의 승인 패널 단추를 누른다. 로그인 잠금이 지키는 탭이고, 누르기 직전에 다시 읽은 화면이 같은 문서의 승인 화면이며 같은
     * 번호와 글의 패널 단추가 있고, 그 가운데 좌표의 맨 위 요소일 때만 누른다. 누르는 동안은 로그인 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을
     * 버린다. 하나라도 어긋나면 누르지 않고 거짓이다. 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다.
     *
     * @param seen 진행 기록이 앞서 승인 화면을 보았는가
     */
    public boolean press(Long userId, LoginTab tab, double origin, ApprovalScreen.Button button, boolean seen) {
        requireNotHeld(userId);
        if (!loginHold.guarded(userId).contains(tab.tab())) {
            return false;
        }
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> {
                LoginScreenScript.Pressed pressed = LoginScreenScript.pressed(BrowserLoginDriver.evaluate(connection,
                    BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.press(button.n(), button.label())));
                ApprovalScreen screen = pressed.screen();
                if (!pressed.ok() || screen.timeOrigin() != origin || !screen.approval(seen) || screen.button(button.n(), button.label()).isEmpty()) {
                    return false;
                }
                for (String type : List.of("mousePressed", "mouseReleased")) {
                    connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", pressed.x(), "y", pressed.y(), "button", "left", "clickCount", 1))
                        .join();
                }
                return true;
            }).orElse(false);
        }
    }


    /**
     * 그 탭의 간편 로그인 단추를 읽는다(설계 「PR7 간편 로그인 단추 알아보기」). 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다.
     * 로그인을 막는 사이트인지는 부르는 쪽이 먼저 본다.
     */
    public Optional<List<ProviderButton>> providers(Long userId, String tab) {
        requireNotHeld(userId);
        return driver.onTab(userId, tab, connection -> LoginScreenScript.providers(
            BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.PROVIDERS)));
    }


    /**
     * 사람이 카드에서 고른 글의 간편 로그인 단추를 로그인 탭에서 누른다. 로그인 잠금이 지키는 탭이고, 다시 읽은 화면에 같은 글의 단추가 있으며 그 가운데
     * 좌표의 맨 위 요소일 때만 누른다. 누르는 동안은 로그인 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을 버린다. 어긋나면 누르지 않고 거짓이다.
     */
    public boolean pressProvider(Long userId, LoginTab tab, String label) {
        requireNotHeld(userId);
        if (!loginHold.guarded(userId).contains(tab.tab())) {
            return false;
        }
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> {
                JsonNode value = LoginFormScript.value(
                    BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.provider(label)));
                if (!value.path("ok").asBoolean(false) || !value.path("x").isNumber() || !value.path("y").isNumber()) {
                    return false;
                }
                for (String type : List.of("mousePressed", "mouseReleased")) {
                    connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", value.path("x").asDouble(), "y", value.path("y").asDouble(),
                        "button", "left", "clickCount", 1)).join();
                }
                return true;
            }).orElse(false);
        }
    }


    private void requireNotHeld(Long userId) {
        if (humans.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }
}
