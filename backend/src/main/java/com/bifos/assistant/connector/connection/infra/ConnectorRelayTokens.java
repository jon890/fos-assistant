package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.shared.config.LiveProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 원격 플러그인 바인딩의 Control Plane 중계 주소를 만들고 표식을 확인한다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격
 * 중계」, 설계 DECISION14).
 *
 * <p>표식은 {@code r<바인딩 번호>.<패딩 없는 base64url HMAC-SHA256>} 이다. 서명 비밀은 서버 비밀값 {@value #SECRET_NAME} 줄이고 처음 쓸 때
 * 만든다. 같은 바인딩은 늘 같은 주소라 다시 설치해도 정의가 바뀌지 않는다. 표식과 비밀은 로그와 예외 메시지에 쓰지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorRelayTokens {
    /** 서명 비밀을 두는 서버 비밀값의 이름이다. */
    public static final String SECRET_NAME = "connector_relay_signing";

    /** 중계 경로다. 보안 설정이 JWT 없이 받는다. */
    public static final String RELAY_PATH = "/internal/connector-relay";

    private static final String HMAC = "HmacSHA256";
    private static final String BROWSER_PATH = "/internal/browser-gateway";
    private static final Pattern TOKEN = Pattern.compile("^r([1-9][0-9]{0,17})\\.([A-Za-z0-9_-]{43})$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ServerSecrets secrets;
    private final LiveProperties<BrowserProperties> browser;


    /**
     * 그 바인딩의 중계 주소다. 플러그인 쪽에서 Control Plane 에 닿는 주소는 브라우저 중계 설정 하나라 그 호스트에 중계 경로를 붙인다. 설정이 비었거나
     * 서명 비밀을 쓸 수 없으면 빈 값이다.
     */
    public Optional<String> relayUrl(long bindingId) {
        String gateway = browser.current().gatewayBaseUrl();
        if (gateway == null || !gateway.endsWith(BROWSER_PATH) || bindingId <= 0) {
            return Optional.empty();
        }
        String base = gateway.substring(0, gateway.length() - BROWSER_PATH.length()) + RELAY_PATH;
        return secret().map(secret -> base + "/r" + bindingId + "." + sign(secret, bindingId));
    }


    /** 표식의 모양과 서명이 맞으면 바인딩 번호를 준다. 어느 까닭으로 거절했는지는 돌려주지 않는다. */
    public Optional<Long> verify(String token) {
        Matcher matcher = token == null ? null : TOKEN.matcher(token);
        if (matcher == null || !matcher.matches()) {
            return Optional.empty();
        }
        long bindingId = Long.parseLong(matcher.group(1));
        Optional<String> secret = secret();
        if (secret.isEmpty()) {
            return Optional.empty();
        }
        byte[] expected = sign(secret.get(), bindingId).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, matcher.group(2).getBytes(StandardCharsets.US_ASCII))
            ? Optional.of(bindingId) : Optional.empty();
    }


    /** 줄이 비어 있으면 한 번 만든다. 두 요청이 함께 만들지 않게 이 객체에서 직렬화한다. KEK 가 없으면 빈 값이다. */
    private Optional<String> secret() {
        if (!secrets.available()) {
            return Optional.empty();
        }
        Optional<String> stored = secrets.read(SECRET_NAME).filter(value -> !value.isBlank());
        if (stored.isPresent()) {
            return stored;
        }
        synchronized (this) {
            Optional<String> again = secrets.read(SECRET_NAME).filter(value -> !value.isBlank());
            if (again.isPresent()) {
                return again;
            }
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String created = HexFormat.of().formatHex(bytes);
            secrets.write(SECRET_NAME, created, Map.of(), null);
            return Optional.of(created);
        }
    }


    private static String sign(String secret, long bindingId) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC));
            byte[] digest = mac.doFinal(String.join("\n", "v1", "relay", Long.toString(bindingId)).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable", ex);
        }
    }
}
