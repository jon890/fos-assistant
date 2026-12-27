package com.bifos.assistant.browser.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이미지 서비스의 테스트 견본을 읽는다. 서비스 테스트와 Control Plane 테스트가 같은 파일을 읽어, 대역이 실제와 다른 모양으로 답하지 않게 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServiceFixtures {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DIRECTORY = "browser-image/tests/fixtures/service";


    public static JsonNode login() {
        return read("login.json");
    }


    public static JsonNode stream() {
        return read("stream.json");
    }


    public static JsonNode signing() {
        return read("signing.json");
    }


    public static JsonNode responses() {
        return read("responses.json");
    }


    /** 읽기 식의 원값에서 조작 대상 줄을 만드는 규칙의 견본이다. 서비스 테스트가 같은 파일을 읽는다. */
    public static JsonNode targets() {
        return read("targets.json");
    }


    /** 비서가 고른 칸에 값을 넣는 요청의 견본이다. 서비스 테스트가 이 요청을 실제 화면에 보낸다. */
    public static JsonNode fill() {
        return read("fill.json");
    }


    /** OAuth 승인 요청 주소 판정의 견본이다. 서비스의 {@code oauthAuthorize} 와 Control Plane 의 {@code OAuthRequests.authorize} 가 같은 답을 내야 한다. */
    public static JsonNode oauth() {
        return read("oauth.json");
    }


    /** Gradle 은 모듈 폴더에서, IDE 는 저장소 루트에서 테스트를 돌릴 수 있어 위로 올라가며 찾는다. */
    private static JsonNode read(String name) {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path file = current.resolve(DIRECTORY).resolve(name);
            if (Files.isRegularFile(file)) {
                try {
                    return JSON.readTree(Files.readAllBytes(file));
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
            current = current.getParent();
        }
        throw new IllegalStateException("browser service fixture not found: " + name);
    }
}
