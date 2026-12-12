package com.bifos.assistant.browser.login.application;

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
 * <p>탭마다 한 번만 누르게 하고, 누른 항목을 인증 탭에서 같은 화면을 다시 만들 때 쓴다. 메모리에 두므로 Control Plane 이 다시 뜨면 사라진다. 누르지 못한 길에서는
 * 부르는 쪽이 {@link #release} 로 지운다. 화면 글(이름표)이 들어 있어 로그에 남기지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SimpleAuthEntries {

    /** 기억을 두는 시간이다. 간편인증 카드의 진행 기록(10분)보다 넉넉하게 두고, 지나면 그 탭에서 다시 누를 수 있다. */
    static final Duration KEPT = Duration.ofMinutes(30);

    private final Clock clock;
    private final Map<Key, Pressed> pressed = new ConcurrentHashMap<>();


    /**
     * 그 탭에서 누르기를 잡는다. 이미 잡혀 있으면 거짓이고 누르지 않는다. 동시에 온 두 요청 가운데 하나만 참을 받는다.
     *
     * @param url 누를 때의 문서 주소
     * @param target 누를 항목의 서명과 화면 이름표
     */
    public boolean reserve(Long userId, String tab, String url, SimpleAuthPlan.Target target) {
        Instant now = clock.instant();
        pressed.values().removeIf(each -> !each.at().plus(KEPT).isAfter(now));
        return pressed.putIfAbsent(new Key(userId, tab), new Pressed(now, page(url), target)) == null;
    }


    /** 누르지 못했다. 기억을 지워 그 탭에서 다시 누를 수 있게 한다. */
    public void release(Long userId, String tab) {
        pressed.remove(new Key(userId, tab));
    }


    /**
     * 그 탭의 지금 문서가 누를 때와 같은 주소이면 누른 항목이다. 새로 연 인증 탭은 누르기 전의 화면으로 열리므로 이 항목을 먼저 눌러야 같은 화면이 된다. 누른 뒤
     * 다른 주소로 간 화면이면 빈 값이다.
     */
    public Optional<SimpleAuthPlan.Target> opener(Long userId, String tab, String url) {
        Pressed found = pressed.get(new Key(userId, tab));
        return found != null && found.at().plus(KEPT).isAfter(clock.instant()) && found.url().equals(page(url)) ? Optional.of(found.target())
            : Optional.empty();
    }


    /** 조각({@code #})을 뗀 주소다. 화면 안의 탭 전환이 조각만 바꾸는 사이트가 있다. */
    private static String page(String url) {
        int hash = url == null ? -1 : url.indexOf('#');
        return url == null ? "" : hash < 0 ? url : url.substring(0, hash);
    }


    private record Key(Long userId, String tab) {
    }

    private record Pressed(Instant at, String url, SimpleAuthPlan.Target target) {
    }
}
