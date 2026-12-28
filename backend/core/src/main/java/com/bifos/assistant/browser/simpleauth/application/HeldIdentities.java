package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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


    private record Held(HeldIdentity identity, Instant until) {
    }


    void hold(Long userId, SimpleAuthValues values) {
        hold(userId, values, List.of());
    }


    void hold(Long userId, SimpleAuthValues values, List<String> choices) {
        Held added = new Held(HeldIdentity.onScreen(values).maskingChoices(choices), clock.instant().plus(LIFETIME));
        entries.compute(userId, (id, held) -> Stream.concat(left(held).stream().filter(each -> !each.identity().same(added.identity())), Stream.of(added)).toList());
    }


    /** 기한이 남은 값이다. 먼저 넣은 것부터 준다. */
    List<HeldIdentity> of(Long userId) {
        return left(entries.get(userId)).stream().map(Held::identity).toList();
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
    public List<int[]> spots(Long userId, String text, boolean ends) {
        return of(userId).stream().flatMap(identity -> identity.spots(text, ends).stream()).toList();
    }


    /** 기한이 지난 값을 지운다. */
    void forgetExpired() {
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
