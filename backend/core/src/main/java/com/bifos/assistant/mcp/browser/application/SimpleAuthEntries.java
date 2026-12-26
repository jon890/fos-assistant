package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.port.SimpleAuthOpeners;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 서버가 대신 누른 간편인증 여는 항목의 기억이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」).
 *
 * <p>기억은 두 가지다. 하나는 그 탭의 같은 문서에서 다시 누르지 않게 하는 기억이고 눌렸을 수 있으면 남는다. 열렸다고 확정한 뒤 화면을 새로 열었으면 다시 누를 수
 * 있다. 카드를 닫고 다시 시작하는 사용자를 막지 않으려는 것이다. 결과를 모르는 누르기는 새 문서에서도 다시 누르지 않는다. 다른 하나는 인증 탭에서 같은 화면을 다시 만들 때 누를 항목이고,
 * 눌러서 같은 사이트의 화면이 열렸다고 확정({@link #confirm})한 것만 돌려준다. 인증 탭의 누르기에는 이동을 끊는 장치가 없어, 경계를 벗어났거나 결과를 모르는
 * 누르기의 항목을 다시 누르지 않는다. 메모리에 두므로 Control Plane 이 다시 뜨면 사라진다. 누르지 못한 길에서는
 * 부르는 쪽이 {@link #release} 로 지운다. 화면 글(이름표)이 들어 있어 로그에 남기지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SimpleAuthEntries implements SimpleAuthOpeners {

    /** 기억을 두는 시간이다. 간편인증 카드의 진행 기록(10분)보다 넉넉하게 두고, 지나면 그 탭에서 다시 누를 수 있다. */
    static final Duration KEPT = Duration.ofMinutes(30);

    /** 화면이 열리지 않는 항목을 새로 고치며 끝없이 누르지 않게, 한 탭에서 잇달아 누르는 수를 묶는다. */
    static final int MAX_PRESSES = 6;

    private final Clock clock;
    private final Map<Key, Pressed> pressed = new ConcurrentHashMap<>();


    /**
     * 그 탭에서 누르기를 잡는다. 이미 잡혀 있으면 거짓이고 누르지 않는다. 앞 누르기가 열렸다고 확정됐고 그 뒤 문서가 새로 열렸을 때만 {@link #MAX_PRESSES}
     * 번까지 다시 잡는다. 동시에 온 두 요청 가운데 하나만 참을 받는다.
     *
     * @param url 누를 때의 문서 주소
     * @param opened 그 문서가 열린 시각. 읽지 못했으면 빈 글이고 앞과 같은 문서로 본다
     * @param target 누를 항목의 서명과 화면 이름표
     */
    public boolean reserve(BrowserKey browserKey, String tab, String url, String opened, SimpleAuthPlan.Target target) {
        Instant now = clock.instant();
        pressed.values().removeIf(each -> !each.at().plus(KEPT).isAfter(now));
        boolean[] taken = {false};
        pressed.compute(new Key(browserKey.userId(), tab), (key, found) -> {
            if (found != null && !found.again(opened)) {
                return found;
            }
            taken[0] = true;
            return new Pressed(now, page(url), opened, target, false, found == null ? 1 : found.count() + 1, found);
        });
        return taken[0];
    }


    /** 눌러서 같은 사이트의 화면이 열렸다. 이 항목을 인증 탭에서 다시 눌러도 되는 것으로 확정한다. 잡아 둔 것이 없으면 아무것도 하지 않는다. */
    public void confirm(BrowserKey browserKey, String tab) {
        pressed.computeIfPresent(new Key(browserKey.userId(), tab), (key, found) -> found.confirmed());
    }


    /** 누르지 못했다. 이번에 잡은 것을 지워 그 탭에서 다시 누를 수 있게 한다. 앞 문서에서 확정한 기억이 있으면 그것으로 되돌린다. */
    public void release(BrowserKey browserKey, String tab) {
        pressed.computeIfPresent(new Key(browserKey.userId(), tab), (key, found) -> found.before());
    }


    @Override
    public Optional<SimpleAuthPlan.Target> opener(BrowserKey browserKey, String tab, String url) {
        Pressed found = pressed.get(new Key(browserKey.userId(), tab));
        return found != null && found.confirm() && found.at().plus(KEPT).isAfter(clock.instant()) && found.url().equals(page(url))
            ? Optional.of(found.target())
            : Optional.empty();
    }


    /** 조각({@code #})을 뗀 주소다. 화면 안의 탭 전환이 조각만 바꾸는 사이트가 있다. */
    private static String page(String url) {
        int hash = url == null ? -1 : url.indexOf('#');
        return url == null ? "" : hash < 0 ? url : url.substring(0, hash);
    }


    /** 같은 탭을 다음 turn 이 이어 쓰므로 맡은 일이 아니라 사용자와 탭으로 찾는다. 일로 나누면 다음 turn 이 같은 항목을 한 번 더 누른다. */
    private record Key(Long userId, String tab) {
    }

    /**
     * @param opened 누른 문서가 열린 시각
     * @param confirm 눌러서 같은 사이트의 화면이 열렸다고 확정했는가
     * @param count 이 탭에서 잇달아 누른 수
     * @param before 이번에 누르지 못했을 때 되돌릴 앞 기억. 확정하면 버린다
     */
    private record Pressed(Instant at, String url, String opened, SimpleAuthPlan.Target target, boolean confirm, int count, Pressed before) {

        private boolean again(String now) {
            return confirm && count < MAX_PRESSES && !now.isBlank() && !opened.isBlank() && !opened.equals(now);
        }


        private Pressed confirmed() {
            return new Pressed(at, url, opened, target, true, count, null);
        }
    }
}
