package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 간편인증으로 화면에 넣은 본인 정보다. 인증 창을 비서가 이어 쓰므로 {@link ModelScreenText} 가 모델에 보낼 글에서 가린다. 칸의 값과 사진은 브라우저 서비스가 가린다. 사이트마다
 * 넣은 칸이 달라 넣을 때마다 한 벌씩 둔다. 메모리에만 두고 {@link #LIFETIME} 이 지나면 지운다.
 */
@Component
@RequiredArgsConstructor
public class HeldIdentities {

    static final Duration LIFETIME = Duration.ofMinutes(30);

    private final Clock clock;
    private final Map<Long, List<Held>> entries = new ConcurrentHashMap<>();
    private final Map<ChoiceView, ReadChoices> choiceViews = new ConcurrentHashMap<>();


    private record ChoiceView(Long userId, Long executionId, String tab, String host) {
    }

    private record ReadChoices(Map<String, List<String>> shown, Instant until) {
    }

    private record Held(HeldIdentity identity, String host, List<String> names, HeldIdentity choices, Instant until) {
    }


    void hold(Long userId, SimpleAuthValues values) {
        hold(userId, values, null, List.of());
    }


    void hold(Long userId, SimpleAuthValues values, String host, List<String> choices) {
        Held added = new Held(HeldIdentity.onScreen(values), choices.isEmpty() ? null : host, List.copyOf(choices), HeldIdentity.NONE.maskingChoices(choices),
            clock.instant().plus(LIFETIME));
        entries.compute(userId, (id, held) -> Stream.concat(left(held).stream().filter(each -> !same(each, added)), Stream.of(added)).toList());
    }


    private static boolean same(Held one, Held two) {
        return one.identity().same(two.identity()) && Objects.equals(one.host(), two.host()) && one.choices().same(two.choices());
    }


    /** 기한이 남은 값이다. 먼저 넣은 것부터 준다. */
    List<HeldIdentity> of(Long userId) {
        return left(entries.get(userId)).stream().map(Held::identity).toList();
    }


    /** 해당 인증 호스트에서 함께 내보일 수 있는 선택지 쌍이다. 저장값이 어느 쪽인지 갖지 않는다. */
    public List<List<String>> choiceNames(Long userId, String host) {
        return left(entries.get(userId)).stream().filter(held -> host != null && host.equalsIgnoreCase(held.host()))
            .map(Held::names).distinct().toList();
    }


    /** 비서에게 내보낸 번호와 선택지 이름만 기억한다. 화면에서 고른 값은 여기에 없다. */
    public void rememberChoices(Long userId, Long executionId, String tab, String host, Map<String, List<String>> shown) {
        ChoiceView key = new ChoiceView(userId, executionId, tab, host);
        if (shown.isEmpty()) {
            choiceViews.remove(key);
        } else {
            choiceViews.put(key, new ReadChoices(Map.copyOf(shown), clock.instant().plus(LIFETIME)));
        }
    }


    Map<String, List<String>> shownChoices(Long userId, Long executionId, String tab, String host) {
        ReadChoices choices = choiceViews.get(new ChoiceView(userId, executionId, tab, host));
        return choices == null || !choices.until().isAfter(clock.instant()) ? Map.of() : choices.shown();
    }


    /** 가릴 값이 남아 있는가. */
    public boolean any(Long userId) {
        return !of(userId).isEmpty();
    }


    /**
     * 글에서 가릴 자리다. 시작과 끝을 준다. 겹칠 수 있다.
     *
     * @param ends 글의 끝에서 끊긴 값도 찾을지
     */
    public List<int[]> spots(Long userId, String host, String text, boolean ends) {
        return left(entries.get(userId)).stream().flatMap(held -> Stream.concat(held.identity().spots(text, ends).stream(),
            host != null && host.equalsIgnoreCase(held.host()) ? held.choices().spots(text, ends).stream() : Stream.empty())).toList();
    }


    /** 기한이 지난 값을 지운다. */
    void forgetExpired() {
        Instant now = clock.instant();
        choiceViews.entrySet().removeIf(entry -> !entry.getValue().until().isAfter(now));
        entries.keySet().forEach(userId -> entries.computeIfPresent(userId, (id, held) -> {
            List<Held> left = left(held);
            return left.isEmpty() ? null : left;
        }));
    }


    private List<Held> left(List<Held> held) {
        Instant now = clock.instant();
        return held == null ? List.of() : held.stream().filter(each -> each.until().isAfter(now)).toList();
    }
}
