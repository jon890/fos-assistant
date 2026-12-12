package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 간편인증 칸 앞의 화면(로그인 방식 고르기, 간편인증 탭)에서 비서가 짚은 여는 항목 하나를 간편인증 도구가 대신 누른다
 * (docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의 「여는 항목 누르기」, 설계 DECISION14).
 *
 * <p>로그인 화면에서는 비서의 화면 조작이 거절되므로 이 길이 아니면 칸까지 가지 못한다. 누르는 것은 탭마다 한 번, 누를 수 있는 요소 하나뿐이다. 글자 칸과
 * 고를 칸, OAuth 승인 주소의 링크, {@code https} 공개 웹이 아닌 화면은 누르지 않는다. 누른 항목은 기억해 두고, 카드 요청이 여는 항목을 적지 않으면
 * 새로 연 인증 탭에서 그 화면을 다시 만들 때 쓴다. 값과 화면 글을 로그에 넣지 않는다. CDP 를 부르므로 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthEntries {

    /** 누른 항목을 기억하는 시간이다. 간편인증 카드가 열려 있을 수 있는 시간과 맞춘다. */
    private static final Duration REMEMBER = Duration.ofMinutes(10);

    private final BrowserLoginDriver driver;
    /** 사용자와 탭마다 누른 항목이다. 다시 뜨면 잊고, 그때는 한 번 더 누를 수 있다. */
    private final Map<String, Pressed> pressed = new ConcurrentHashMap<>();
    /** 누른 뒤 화면이 바뀌기를 기다리는 간격과 상한이다. 테스트가 줄인다. */
    private volatile Duration poll = Duration.ofMillis(300);
    private volatile Duration limit = Duration.ofSeconds(5);


    /** 누른 결과다. */
    public enum Outcome {
        /** 눌렀고 새 글자 칸이 나왔다. 비서가 화면을 다시 읽고 카드를 청한다. */
        OPENED,
        /** 눌렀지만 새 글자 칸이 나오지 않았다. 다시 누르지 않고 원격 화면으로 넘긴다. */
        NO_FIELDS,
        /** 이 탭에서 이미 한 번 눌렀다. 다시 누르지 않고 원격 화면으로 넘긴다. */
        ALREADY,
        /** 적은 요소가 화면에 없거나 누를 수 있는 요소가 아니다. 누르지 않았다. */
        INVALID,
        /** {@code https} 최상위 공개 웹 화면이 아니다. 누르지 않았다. */
        BLOCKED,
        /** 화면을 읽지 못했다. */
        UNREADABLE
    }

    private record Pressed(String host, SimpleAuthPlan.Target entry, long at) {
    }


    void timing(Duration pollEvery, Duration upTo) {
        this.poll = pollEvery;
        this.limit = upTo;
    }


    /** 그 탭에서 비서가 적은 여는 항목({@code ref}, 읽기 도구의 요소 번호)을 누르고 간편인증 칸이 나오는지 본다. 탭마다 한 번만 누른다. */
    public Outcome open(Long userId, String tab, String ref) {
        String key = key(userId, tab);
        if (remembered(key).isPresent()) {
            return Outcome.ALREADY;
        }
        return driver.onTab(userId, tab, connection -> open(connection, key, ref)).orElse(Outcome.UNREADABLE);
    }


    /** 그 탭에서 이 도구가 누른 여는 항목이다. 판정한 화면과 호스트가 같을 때만 준다. */
    public Optional<SimpleAuthPlan.Target> entry(Long userId, String tab, String host) {
        return remembered(key(userId, tab)).filter(each -> each.host().equals(host)).map(Pressed::entry);
    }


    private Outcome open(CdpConnection connection, String key, String ref) {
        long context = BrowserLoginDriver.isolatedContext(connection);
        JsonNode raw = BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.digest(List.of(ref)));
        LoginScreenDigest digest = LoginScreenScript.digest(raw);
        if (!digest.https() || LoginSites.site(digest.host()).isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
            return Outcome.BLOCKED;
        }
        Optional<LoginScreenDigest.Element> element = digest.element(LoginScreenScript.refs(raw).get(ref))
            .filter(each -> each.frame() == 0 && !each.disabled() && SimpleAuthScreens.pressable(each) && !OAuthRequests.authorize(each.href()));
        if (element.isEmpty()) {
            return Outcome.INVALID;
        }
        SimpleAuthPlan.Target target = new SimpleAuthPlan.Target(digest.signatures().get(element.get().n()), element.get().label());
        Set<String> before = fieldSignatures(digest);
        // 누르기 전에 적는다. 누르다 실패해도 같은 탭에서 다시 누르지 않는다
        pressed.put(key, new Pressed(digest.host(), target, System.nanoTime()));
        if (!SimpleAuthScreens.press(connection, digest, target)) {
            return Outcome.INVALID;
        }
        log.info("simple auth entry pressed");
        return awaitFields(connection, digest.timeOrigin(), before) ? Outcome.OPENED : Outcome.NO_FIELDS;
    }


    /** 새 글자 칸(이름, 생년월일, 휴대폰 같은 본인 정보 칸이 될 수 있는 것)이 나올 때까지 다시 읽는다. 문서가 바뀌었으면 보이는 글자 칸이 모두 새 칸이다. */
    private boolean awaitFields(CdpConnection connection, double origin, Set<String> before) {
        long deadline = System.nanoTime() + limit.toNanos();
        do {
            BrowserLoginDriver.sleep(poll);
            LoginScreenDigest digest;
            try {
                digest = SimpleAuthScreens.read(connection);
            } catch (IllegalStateException | CompletionException ex) {
                // 문서가 바뀌는 중이다. 다음 차례에 다시 읽는다
                continue;
            }
            Set<String> now = fieldSignatures(digest);
            if (digest.timeOrigin() != origin ? !now.isEmpty() : !before.containsAll(now)) {
                return true;
            }
        } while (System.nanoTime() < deadline);
        return false;
    }


    private static Set<String> fieldSignatures(LoginScreenDigest digest) {
        Map<Integer, String> signatures = digest.signatures();
        return digest.elements().stream().filter(each -> each.frame() == 0 && !each.disabled())
            .filter(each -> each.password() || (each.tag().equals("input") && SimpleAuthScreens.TEXT_TYPES.contains(each.type())))
            .map(each -> signatures.get(each.n())).collect(Collectors.toSet());
    }


    private Optional<Pressed> remembered(String key) {
        long now = System.nanoTime();
        pressed.values().removeIf(each -> now - each.at() > REMEMBER.toNanos());
        return Optional.ofNullable(pressed.get(key));
    }


    private static String key(Long userId, String tab) {
        return userId + "\n" + tab;
    }
}
