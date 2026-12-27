package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.service.application.port.BrowserServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 컨테이너 열쇠를 만드는 서버 비밀값 {@value #SECRET_NAME} 이다(docs/features/browser/browser-service/design.md 의 「열쇠」).
 *
 * <p>처음 쓸 때 32바이트를 만들어 KEK 로 감싼 줄에 둔다. 사람이 값을 다루지 않고 새로 만드는 단추도 두지 않는다.
 *
 * <p>KEK 가 없는 설치에서는 저장하지 않고 이 프로세스의 메모리에만 둔다(ADR-20261120 / server-secret 의 예외, 사용자 결정 2026-12-09). Control Plane 이
 * 다시 뜨면 값이 바뀌므로 {@link #persistent()} 가 거짓일 때 켜져 있던 브라우저는 다음에 쓸 때 한 번 껐다 켜진다. 값은 로그와 예외 메시지에 쓰지 않는다.
 *
 * <p>KEK 가 있어도 이번 기동에서 값을 새로 만들었으면 앞 기동이 넘긴 열쇠와 맞지 않는다. KEK 를 나중에 넣었거나 저장된 줄을 잃은 경우다. 그때도
 * {@link #persistent()} 는 거짓이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserServiceSecret implements BrowserServiceKeys {

    /** 서버 비밀값의 이름이다. */
    public static final String SECRET_NAME = "browser_service";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ServerSecrets secrets;
    /** 한 번 읽거나 만든 값이다. 값은 바뀌지 않으므로 다시 읽지 않는다. */
    private byte[] cached;
    /** 이번 기동에서 값을 새로 만들었는가. */
    private boolean createdNow;


    /** 앞 기동이 넘긴 열쇠를 이번 기동이 다시 만들 수 있는가. 저장돼 있던 값을 읽었을 때만 참이다. 이번에 새로 만들었으면 거짓이다. */
    @Override
    public synchronized boolean persistent() {
        secret();
        return !createdNow;
    }


    /** 서버 비밀값이다. 없으면 만든다. */
    public synchronized byte[] secret() {
        if (cached == null) {
            cached = secrets.available() ? stored() : created("memory");
        }
        return cached.clone();
    }


    @Override
    public byte[] key(BrowserRef browser) {
        return ServiceKeys.containerKey(secret(), browser.value());
    }


    private byte[] stored() {
        Optional<byte[]> existing = secrets.read(SECRET_NAME).flatMap(BrowserServiceSecret::decode);
        if (existing.isPresent()) {
            return existing.get();
        }
        byte[] value = created("stored");
        secrets.write(SECRET_NAME, Base64.getEncoder().encodeToString(value), Map.of(), null);
        return value;
    }


    private byte[] created(String place) {
        createdNow = true;
        byte[] value = new byte[ServiceKeys.KEY_BYTES];
        RANDOM.nextBytes(value);
        log.info("browser service secret created place={}", place);
        return value;
    }


    private static Optional<byte[]> decode(String text) {
        try {
            byte[] value = Base64.getDecoder().decode(text);
            return value.length == ServiceKeys.KEY_BYTES ? Optional.of(value) : Optional.empty();
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
