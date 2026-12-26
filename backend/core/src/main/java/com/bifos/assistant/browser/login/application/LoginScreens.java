package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.AimedScreen;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 탭의 화면 요약을 읽고, 판단이나 사람이 고른 요소를 누른다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」,
 * 「PR8 단계와 카드」). 누르는 것은 로그인 잠금이 지키는 탭에서, 같은 문서의 같은 번호와 이름표인 요소가 그 가운데 좌표의 맨 위 요소일 때뿐이다.
 * 누르는 동안은 로그인 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을 버린다. 화면 글을 로그와 예외 메시지에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginScreens {

    /** 잘라 낸 그림의 base64 글자 상한이다. 넘으면 그림이 아닌 큰 영역으로 보고 보내지 않는다. */
    static final int MAX_PICTURE = 200_000;

    /** 로그인의 끝을 본 화면을 다시 판단하지 않는 시간이다. 끝 판단이 틀렸으면 이 시간 뒤에 다시 판단한다. */
    static final Duration ENDED_FOR = Duration.ofMinutes(2);

    private final BrowserLoginDriver driver;
    private final LoginReads reads;
    private final BrowserLoginLink service;
    private final BrowserLoginHold loginHold;
    /** 사용자마다 마지막으로 로그인의 끝을 본 화면이다. 지문과 때만 둔다. */
    private final Map<Long, EndedScreen> ended = new ConcurrentHashMap<>();


    private record EndedScreen(String print, Instant at) {
    }


    /** 그 사용자의 로그인이 그 화면에서 끝났다. */
    void ended(Long userId, LoginScreenDigest digest, Instant now) {
        ended.values().removeIf(each -> !each.at().plus(ENDED_FOR).isAfter(now));
        ended.put(userId, new EndedScreen(digest.contentPrint(), now));
    }


    /**
     * 그 화면이 {@link #ENDED_FOR} 안에 로그인의 끝을 본 화면과 같은가. 주소와 글, 요소가 모두 같을 때만 참이다. 탭과 문서가 열린 때는 보지 않는다. 끝난 뒤 작업
     * 탭이 같은 화면을 새로 열기 때문이다.
     */
    boolean justEnded(Long userId, LoginScreenDigest digest, Instant now) {
        EndedScreen last = ended.get(userId);
        return last != null && last.at().plus(ENDED_FOR).isAfter(now) && last.print().equals(digest.contentPrint());
    }


    /** 로그인 흐름이 그 탭의 화면 요약을 읽는다. 읽지 못하면 빈 값이다. 카드에서 사람이 부른 것이라 사람 차지 동안에도 읽는다. */
    public Optional<LoginScreenDigest> digest(BrowserKey browserKey, String tab) {
        return read(browserKey, tab, List.of(), BrowserScreenLink.LOGIN);
    }


    /**
     * 결제와 주문서 판정이 작업 탭의 화면 요약을 읽는다. 브라우저 서비스가 실제 호출 목적을 동작 기록에 남기도록 {@link BrowserScreenLink#SYSTEM} 으로 읽는다.
     * 읽지 못하면 빈 값이다.
     */
    public Optional<LoginScreenDigest> systemDigest(BrowserKey browserKey, String tab) {
        return read(browserKey, tab, List.of(), BrowserScreenLink.SYSTEM);
    }


    /**
     * 조작 도구가 노리는 요소({@code refs}, 읽기 식의 요소 번호)를 꼭 담은 화면 요약과, 그 요소들의 요약 번호다. 보이는 요소가 많아 고를 때 그 요소가 빠지지 않는다(설계 「PR9 비서
     * 도구 거절」). 비서 도구가 부르므로 {@link BrowserScreenLink#TOOL} 로 읽는다. 사람이 쥔 동안 비서 도구는 차례 줄이 먼저 막는다(browser-lock 설계 「주인 판정」).
     *
     * <p>공개 웹이 아닌 탭이거나 앞 이미지가 HTTP 읽기를 거절하면 글과 요소 없이 쿼리를 뗀 주소만 담은 요약을 돌려준다. 부르는 쪽이 판정 가능 여부를 정한다. 읽지 못하면 빈 값이다.
     */
    public Optional<AimedScreen> aimed(BrowserKey browserKey, String tab, List<String> refs) {
        try {
            Optional<LoginServiceScreen> read = reads.with(browserKey, target -> reads.read(target, tab,
                reads.purpose(browserKey, tab, BrowserScreenLink.TOOL), refs, BrowserScreenLink.TOOL));
            if (read.isPresent()) {
                return read.map(screen -> new AimedScreen(screen.digest(), screen.refs()));
            }
        } catch (RuntimeException ex) {
            log.debug("login screen read failed cause={}", FailureCause.trace(ex));
        }
        try {
            return reads.with(browserKey, target -> reads.tabUrl(target, tab).filter(url -> !BrowserLoginDriver.https(url) || BrowserTabControl.nonPublicAddress(url))
                .map(url -> new AimedScreen(new LoginScreenDigest(LoginScreenDigest.pathOnly(url), "", 0, List.of(), List.of(), List.of()))).orElse(null));
        } catch (RuntimeException ex) {
            log.debug("login screen tab lookup failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    private Optional<LoginScreenDigest> read(BrowserKey browserKey, String tab, List<String> refs, String caller) {
        try {
            return reads.with(browserKey, target -> reads.screen(target, tab, reads.purpose(browserKey, tab, caller), refs, caller));
        } catch (RuntimeException ex) {
            log.debug("login screen read failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    /**
     * 그 문서({@code doc})의 요소를 누른다({@code login.press}). 로그인 잠금이 지키는 탭이 아니거나, 지금 화면에서 같은 문서의 같은 요소를 찾지 못했으면
     * 누르지 않는다. 서비스가 보이고 가리지 않은 같은 요소만 누르고, 끼워진 화면 요소는 그 화면 위치를 더한 좌표를 누른다. 누르지 못했으면 누르기 요청을
     * 보냈는지까지 알린다. 브라우저 서비스는 클릭 도중의 오류도 누르기 전 거절과 같은 코드로 돌려줘, 요청을 보낸 뒤의 실패는 눌렸는지 모르는 것으로 본다.
     */
    public PressOutcome attempt(BrowserKey browserKey, LoginTab tab, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        return loginHold.guarded(browserKey.userId()).contains(tab.tab()) ? press(browserKey, tab.tab(), doc, element) : PressOutcome.NOT_SENT;
    }


    /**
     * 앱에서 마친 뒤 누르는 사이트의 확인 단추를 누른다. 코드를 띄운 화면에서 눌러야 그 코드의 로그인이 끝나므로, 비서가 보던 탭이면 그 탭에서 누른다. 비서가 보던
     * 탭에서 누르는 것은 이 단추뿐이고 값은 넣지 않는다. 그 밖의 확인은 {@link #attempt} 와 같다.
     */
    PressOutcome confirm(BrowserKey browserKey, String tab, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        return press(browserKey, tab, doc, element);
    }


    private PressOutcome press(BrowserKey browserKey, String tab, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        boolean[] sent = {false};
        try (BrowserUsageHandle ignored = driver.agentHold(browserKey, tab)) {
            return driver.onService(browserKey, target -> {
                LoginServiceScreen screen = screen(browserKey, target, tab);
                boolean same = screen.digest().element(element.n()).filter(element::equals).flatMap(screen.digest()::docOf).filter(doc::equals).isPresent();
                if (!same || screen.pick(element.n()).isEmpty()) {
                    return PressOutcome.NOT_SENT;
                }
                sent[0] = true;
                return click(target, tab, reads.purpose(browserKey, tab, BrowserScreenLink.LOGIN), screen, element) ? PressOutcome.PRESSED : PressOutcome.UNKNOWN;
            }).orElse(sent[0] ? PressOutcome.UNKNOWN : PressOutcome.NOT_SENT);
        }
    }


    /**
     * 그 문서({@code origin})의 그림 요소를 잘라 PNG data URL 로 돌려준다({@code login.picture}). 그림 글자 보안문자를 카드 응답에만 보낼 때 쓴다. 문서가
     * 바뀌었거나, 그림이 아니거나, 화면 넓이의 절반 이상이면 빈 값이다. 그림은 진행 기록과 로그에 두지 않는다(설계 DECISION52).
     */
    public Optional<String> capture(BrowserKey browserKey, String tab, double origin, LoginScreenDigest.Element element) {
        // 그림 자르기는 최상위 좌표만 다룬다. 끼워진 화면의 그림은 요약에 담지 않는다
        if (element.frame() != 0) {
            return Optional.empty();
        }
        return driver.onService(browserKey, target -> {
            LoginServiceScreen screen = screen(browserKey, target, tab);
            Optional<LoginElementPick> pick = screen.digest().timeOrigin() == origin
                ? screen.digest().element(element.n()).filter(element::equals).flatMap(found -> screen.pick(found.n())) : Optional.empty();
            if (pick.isEmpty()) {
                return null;
            }
            try {
                String data = service.call(target, BrowserLoginLink.Action.PICTURE,
                    request(tab, reads.purpose(browserKey, tab, BrowserScreenLink.LOGIN), screen, pick.get())).path("picture").asString("");
                return data.startsWith("data:image/png;base64,") && data.length() <= MAX_PICTURE + 22 ? data : null;
            } catch (BrowserLoginLink.Refused refused) {
                return null;
            }
        });
    }


    /**
     * 같은 글의 단추 모양 요소가 하나뿐일 때 그 요소를 누른다. 기억한 간편 로그인 단추를 다시 누를 때 쓴다. 누르는 순간의 최상위 화면이 그 사이트(등록
     * 도메인) 아래가 아니면 누르지 않는다. 사람 없이 누르는 간편 로그인 단추의 경계다(스펙 REQ30). 어긋나면 누르지 않고 거짓이다.
     *
     * @param site 로그인 탭의 사이트(등록 도메인)
     */
    public boolean pressLabel(BrowserKey browserKey, LoginTab tab, String site, String name, String label) {
        if (!loginHold.guarded(browserKey.userId()).contains(tab.tab())) {
            return false;
        }
        try (BrowserUsageHandle ignored = driver.agentHold(browserKey, tab.tab())) {
            return driver.onService(browserKey, target -> {
                LoginServiceScreen screen = screen(browserKey, target, tab.tab());
                if (!LoginSites.belongs(screen.digest().host(), site)) {
                    return false;
                }
                return button(screen.digest(), name, label).map(element -> click(target, tab.tab(), "login", screen, element)).orElse(false);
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


    private LoginServiceScreen screen(BrowserKey browserKey, Target target, String tab) {
        return reads.read(target, tab, reads.purpose(browserKey, tab, BrowserScreenLink.LOGIN), List.of(), BrowserScreenLink.LOGIN);
    }


    /** 그 요소를 누른다. 서비스가 거절하면 거짓이다. */
    private boolean click(Target target, String tab, String purpose, LoginServiceScreen screen, LoginScreenDigest.Element element) {
        Optional<LoginElementPick> pick = screen.pick(element.n());
        if (pick.isEmpty()) {
            return false;
        }
        try {
            return service.call(target, BrowserLoginLink.Action.PRESS, request(tab, purpose, screen, pick.get())).path("pressed").asBoolean(false);
        } catch (BrowserLoginLink.Refused refused) {
            log.info("login press refused code={}", refused.code());
            return false;
        }
    }


    /**
     * 그 요소를 가리키는 요청이다. 읽은 문서 목록과 요소가 든 문서를 붙인다.
     *
     * @param purpose 그 탭의 용도. 누르기는 로그인 탭({@code login})에서 하고, 비서가 보던 탭({@code work})에서는 앱에서 마친 뒤의 확인 단추와 그림만 다룬다
     */
    private static Map<String, Object> request(String tab, String purpose, LoginServiceScreen screen, LoginElementPick pick) {
        String host = screen.digest().host();
        return Map.of("tabId", tab, "purpose", purpose, "site", LoginReads.site(host), "host", host, "documents", screen.documents(), "frameId",
            pick.frameId(), "target", pick.request());
    }
}
