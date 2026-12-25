package com.bifos.assistant.browser.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.testsupport.ApplicationSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** 플러그인 값 조회와 OAuth 통로가 함께 쓰는 주소 설정의 확인을 본다. 규칙은 {@code docs/features/browser/user-browser/flow.md} 의 「설정(사용자 브라우저)」 이다. */
class BrowserPropertiesTest {

    private static final String BASE = "https://control-plane.example.test/internal/browser-gateway";


    @Test
    @DisplayName("사람을 기다릴 때의 유휴 시간이 기본 유휴 시간보다 짧으면 기본 유휴 시간으로 끌어올린다")
    void raisesWaitHoldToIdle() {
        BrowserProperties properties = new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(40), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, null);

        assertThat(properties.waitHoldTimeout()).isEqualTo(Duration.ofMinutes(40));
    }


    @Test
    @DisplayName("서비스가 다시 뜨기를 기다리는 시간은 application.yml 의 값이 양수이고, 0 이하면 기동을 멈춘다")
    void serviceRestartWaitHasPositiveDefault() {
        assertThat(ApplicationSettings.of(BrowserProperties.class).serviceRestartWait()).isPositive();
        assertThatThrownBy(() -> new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30), null, Duration.ZERO, 4, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("service-restart-wait");
    }


    @Test
    @DisplayName("주소는 비어 있어도 기동하고 값이 있으면 그대로 읽는다")
    void startsWhenGatewayUrlIsBlank() {
        assertThat(properties(BASE).gatewayBaseUrl()).isEqualTo(BASE);
        assertThat(properties("http://cp.example.test:8080/internal/browser-gateway").gatewayBaseUrl())
            .isEqualTo("http://cp.example.test:8080/internal/browser-gateway");
        assertThat(properties("").gatewayBaseUrl()).isEmpty();
        assertThat(properties(null).gatewayBaseUrl()).isNull();
    }


    @Test
    @DisplayName("주소가 /internal/browser-gateway 로 끝나지 않거나 http 가 아니면 기동을 멈추고 값을 메시지에 싣지 않는다")
    void rejectsGatewayUrlWithWrongShape() {
        for (String url : new String[] {
            "https://control-plane.example.test/internal/browser-gateway/",
            "https://control-plane.example.test/internal/other",
            "ftp://control-plane.example.test/internal/browser-gateway"
        }) {
            assertThatThrownBy(() -> properties(url))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway-base-url")
                .hasMessageNotContaining("control-plane.example.test");
        }
    }


    @Test
    @DisplayName("표식을 붙인 주소가 대시보드의 검사를 지나지 못하면 기동을 멈추고 값을 메시지에 싣지 않는다")
    void rejectsGatewayUrlTheDashboardWouldRefuse() {
        for (String url : new String[] {
            "https://control_plane.example.test/internal/browser-gateway",
            "https://control-plane.example.test/a%20b/internal/browser-gateway"
        }) {
            assertThatThrownBy(() -> properties(url))
                .as(url)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway-base-url")
                .hasMessageNotContaining("example.test");
        }
    }


    @Test
    @DisplayName("기존 환경에 옛 중계 서명 비밀 설정이 남아 있어도 값을 확인하지 않고 기동하며 주소는 그대로 읽는다")
    void ignoresLeftoverGatewaySecret() {
        MapConfigurationPropertySource source = new MapConfigurationPropertySource(Map.of(
            "assistant.browser.memory-mb", "1024",
            "assistant.browser.max-running", "2",
            "assistant.browser.idle-timeout", "10m",
            "assistant.browser.start-timeout", "30s",
            "assistant.browser.screen-timeout", "30m",
            "assistant.browser.wait-hold-timeout", "30m",
            "assistant.browser.gateway-base-url", BASE,
            "assistant.browser.gateway-secret", "too-short"));

        BrowserProperties bound = new Binder(source).bind("assistant.browser", BrowserProperties.class).get();

        assertThat(bound.gatewayBaseUrl()).isEqualTo(BASE);
    }


    private static BrowserProperties properties(String gatewayBaseUrl) {
        return new BrowserProperties(
            false,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            1024,
            null,
            null,
            null,
            2,
            Duration.ofMinutes(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            gatewayBaseUrl, Duration.ofSeconds(10), 4, null);
    }


    @Test
    @DisplayName("중계 주소의 모양 검사는 대시보드 plugin 의 정규식과 같은 글이다")
    void matchesDashboardOwnerBrowserPattern() throws IOException {
        String schema = Files.readString(Path.of("../hermes/plugins/dashboard-profile-api/connector_schema.py"));
        Matcher declared = Pattern.compile("OWNER_BROWSER_VALUE_RE = re\\.compile\\(r\"([^\"]+)\"\\)")
            .matcher(schema);

        assertThat(declared.find()).as("대시보드에 OWNER_BROWSER_VALUE_RE 가 있어야 한다").isTrue();
        assertThat(BrowserProperties.OWNER_BROWSER_VALUE.pattern()).isEqualTo(declared.group(1));
    }
}
