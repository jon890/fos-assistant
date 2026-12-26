package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 화면에 넣은 본인 정보를 비서에게 줄 글에서 가린다. 인증 창을 비서가 이어 쓰므로 사이트가 되보인 값이 모델에 가지 않게 한다. 칸의 값과 사진은 브라우저 서비스가
 * 가린다. 메모리에만 두고 {@link #LIFETIME} 이 지나면 잊는다.
 */
@Component
@RequiredArgsConstructor
public class HeldIdentities {

    static final Duration LIFETIME = Duration.ofMinutes(30);

    private final Clock clock;
    private final Map<Long, Held> entries = new ConcurrentHashMap<>();


    private record Held(HeldIdentity identity, Instant until) {
    }


    void hold(Long userId, SimpleAuthValues values) {
        entries.put(userId, new Held(HeldIdentity.onScreen(values), clock.instant().plus(LIFETIME)));
    }


    /** 가릴 값이 있으면 글을 가리는 함수다. 없으면 빈 값이다. */
    public Optional<UnaryOperator<String>> mask(Long userId) {
        Held held = entries.computeIfPresent(userId, (id, each) -> each.until().isAfter(clock.instant()) ? each : null);
        return Optional.ofNullable(held).map(each -> each.identity()::masked);
    }
}
