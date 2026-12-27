package com.bifos.assistant.browser.service.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.service.FakeServiceRoutes;
import com.bifos.assistant.browser.service.ServiceFixtures;
import java.util.Base64;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.service.application.BrowserServiceClient;
import com.bifos.assistant.browser.service.application.BrowserServiceLogins;
import com.bifos.assistant.browser.service.application.BrowserServiceSecret;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.testsupport.InMemoryServerSecrets;
import java.time.Clock;
import java.util.Optional;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

class LoginCipherTest {
    private final JsonNode fixture = ServiceFixtures.login();
    private final byte[] key = Base64.getDecoder().decode(fixture.path("key").asString());
    private final JsonNode parts = fixture.path("parts");


    @Test
    @DisplayName("이미지와 같은 한글 로그인 요청과 결과를 같은 바이트로 봉인하고 연다")
    void matchesBothDirections() {
        LoginCipher cipher = cipher(parts, key);
        for (String direction : List.of("request", "response")) {
            JsonNode envelope = fixture.path("sealed").path(direction);
            byte[] iv = Base64.getDecoder().decode(envelope.path("iv").asString());
            byte[] plain = JsonMapper.builder().build().writeValueAsBytes(fixture.path("plain"));
            assertThat(cipher.seal(plain, iv, direction)).isEqualTo(envelope);
            assertThat(cipher.open(envelope, direction)).isEqualTo(fixture.path("plain"));
        }
    }


    @Test
    @DisplayName("다른 요청과 컨테이너의 응답, 방향을 뒤집은 요청과 변조한 태그를 거절한다")
    void rejectsUnboundResult() {
        JsonNode envelope = fixture.path("sealed").path("response");
        for (String field : List.of("caller", "path", "nonce", "time", "deadline", "method")) {
            var changed = ((ObjectNode)parts).deepCopy().put(field, "other");
            assertThatThrownBy(() -> cipher(changed, key).response(envelope)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> cipher(parts, new byte[32]).response(envelope)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cipher(parts, key).open(envelope, "request")).isInstanceOf(IllegalArgumentException.class);
        var altered = ((ObjectNode)envelope).deepCopy().put("tag", Base64.getEncoder().encodeToString(new byte[16]));
        assertThatThrownBy(() -> cipher(parts, key).response(altered)).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("쿠키 삭제는 컨테이너의 서명과 요청에 묶인 봉인 안에서 성공이 확인될 때만 끝난다")
    void acceptsOnlyAuthenticatedConfirmation() {
        JsonMapper json = JsonMapper.builder().build();
        BrowserServiceSecret secret = new BrowserServiceSecret(new InMemoryServerSecrets());
        Target target = new Target(new BrowserRef("container"));
        byte[] container = ServiceKeys.containerKey(secret.secret(), target.browser().value());
        byte[] auth = ServiceKeys.authKey(container);
        for (String mode : List.of("ok", "unsealed", "wrongDirection", "unsigned", "notCleared")) {
            BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), request -> {
                String path = request.uri().getPath();
                String caller = request.headers().get(ServiceSignature.CALLER);
                String time = request.headers().get(ServiceSignature.TIME);
                String deadline = request.headers().get(ServiceSignature.DEADLINE);
                String nonce = request.headers().get(ServiceSignature.NONCE);
                assertThat(path).isEqualTo("/v1/cookies.clear");
                assertThat(caller).isEqualTo("system");
                assertThat(request.headers().get(ServiceSignature.SIGNATURE)).isEqualTo(
                    ServiceSignature.request(auth, "POST", path, caller, time, deadline, nonce, request.body()));
                LoginCipher cipher = new LoginCipher(container, "POST", path, caller, time, deadline, nonce);
                assertThat(cipher.open(json.readTree(request.body()), "request").path("domains").path(0).asString()).isEqualTo("example.com");
                var result = json.createObjectNode().put("cleared", !mode.equals("notCleared"));
                var sealed = cipher.seal(json.writeValueAsBytes(result), new byte[12], mode.equals("wrongDirection") ? "request" : "response");
                byte[] body = json.writeValueAsBytes(Map.of("ok", true, "result", mode.equals("unsealed") ? result : sealed));
                String signature = mode.equals("unsigned") ? null : ServiceSignature.response(auth, nonce, 200, body);
                return Optional.of(new ServiceResponse(200, signature, body));
            }, null, Clock.systemUTC());
            BrowserServiceLogins service = new BrowserServiceLogins(client);
            if (mode.equals("ok")) {
                service.clearCookies(target, List.of("example.com"));
            } else {
                assertThatThrownBy(() -> service.clearCookies(target, List.of("example.com"))).as(mode).isInstanceOf(IllegalStateException.class);
            }
        }
    }


    private static LoginCipher cipher(JsonNode parts, byte[] key) {
        return new LoginCipher(key, parts.path("method").asString(), parts.path("path").asString(), parts.path("caller").asString(),
            parts.path("time").asString(), parts.path("deadline").asString(), parts.path("nonce").asString());
    }
}
