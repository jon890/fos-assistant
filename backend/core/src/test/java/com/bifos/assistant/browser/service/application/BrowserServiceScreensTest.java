package com.bifos.assistant.browser.service.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Document;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Done;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PluginTab;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Refused;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Rules;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Screen;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Tabs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Unreachable;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.service.FakeServiceEndpoint;
import com.bifos.assistant.browser.service.ServiceFixtures;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.InMemoryServerSecrets;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 지금 화면 동작의 요청 본문과 응답 검증이다. 서비스 대역은 이미지와 함께 쓰는 응답 견본으로 답한다. */
class BrowserServiceScreensTest {

    private static final String CONTAINER = "container-a";
    private static final Target TARGET = new Target(CONTAINER, URI.create("http://browser-host:9000"));
    private static final List<OwnedSite> OWNED = List.of(new OwnedSite("mail.example", "probe"));
    private static final Rules RULES = new Rules(OWNED, List.of(new PluginTab("P1", true, false)), Set.of("K1"), Set.of("R1"), Set.of("L1"));

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);
    private final BrowserServiceSecret secret = new BrowserServiceSecret(new InMemoryServerSecrets());
    private final FakeServiceEndpoint service = new FakeServiceEndpoint(clock, ServiceKeys.containerKey(secret.secret(), CONTAINER));
    private final List<ServiceRequest> sent = new ArrayList<>();
    /** 앞에서부터 이 횟수만큼은 닿지 못한다. */
    private int unreachable;
    private final BrowserServiceScreens screens = screens();


    @Test
    @DisplayName("읽기는 요청 한 번에 판정 목록을 모두 담아 보내고 읽기 식의 원값과 주소를 돌려준다")
    void readSendsRulesOnce() {
        BrowserScreenLink.Reply<Screen> reply = screens.read(TARGET, RULES);

        assertThat(reply).isInstanceOfSatisfying(Done.class, done -> {
            Screen screen = (Screen)done.value();
            assertThat(screen.tabId()).isEqualTo("A");
            assertThat(screen.beforeUrl()).isEqualTo("https://screen.example/");
            assertThat(screen.afterUrl()).isEqualTo("https://screen.example/");
            assertThat(screen.page().path("text").asString()).isEqualTo("합성 문서");
            assertThat(screen.image()).isNull();
        });
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.read");
        assertThat(sent.getFirst().headers().get(ServiceSignature.CALLER)).isEqualTo("tool");
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("blockedSites")).as("그룹 차단 목록은 없어져 빈 목록으로 보낸다").isEmpty();
        assertThat(body.path("ownedSites").toString()).isEqualTo("[{\"host\":\"mail.example\",\"connectorId\":\"probe\"}]");
        assertThat(body.path("pluginTabs").get(0).path("id").asString()).isEqualTo("P1");
        assertThat(body.path("pluginTabs").get(0).path("active").asBoolean()).isTrue();
        assertThat(body.path("excludedTabIds").toString()).isEqualTo("[\"K1\"]");
        assertThat(body.path("busyRootTabIds").path("relay").toString()).isEqualTo("[\"R1\"]");
        assertThat(body.path("busyRootTabIds").path("login").toString()).isEqualTo("[\"L1\"]");
    }


    @Test
    @DisplayName("사진은 요청 한 번으로 JPEG base64 를 돌려주고 화면 글은 담지 않는다")
    void screenshotReturnsImage() {
        assertThat(screens.screenshot(TARGET, RULES)).isInstanceOfSatisfying(Done.class, done -> {
            Screen screen = (Screen)done.value();
            assertThat(screen.image()).isEqualTo("/9j/2Q==");
            assertThat(screen.page()).isNull();
        });
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/screen.screenshot");
    }


    @Test
    @DisplayName("문서 한 건은 주소와 맡는 사이트를 보내고 본문을 풀어 돌려준다")
    void documentReturnsHtml() {
        assertThat(screens.document(TARGET, "https://screen.example/", OWNED)).isInstanceOfSatisfying(Done.class, done -> {
            Document document = (Document)done.value();
            assertThat(document.status()).isEqualTo(200);
            assertThat(document.afterUrl()).isEqualTo("https://screen.example/");
            assertThat(new String(document.html(), StandardCharsets.UTF_8)).isEqualTo("<html>");
            assertThat(document.contentType()).isEqualTo("text/html");
        });
        JsonNode body = service.bodies().getFirst();
        assertThat(body.path("url").asString()).isEqualTo("https://screen.example/");
        assertThat(body.path("ownedSites")).hasSize(1);
        assertThat(body.path("blockedSites")).isEmpty();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "blocked_site", "tab_in_use", "page_changed", "page_unreachable", "tab_crashed", "secret_visible", "too_large", "timeout", "chromium_unreachable"})
    @DisplayName("서비스가 서명한 실패는 그 code 를 그대로 돌려주고 다시 보내지 않는다")
    void signedFailureKeepsCode(String code) {
        service.answerWith("screen.read", code);

        assertThat(screens.read(TARGET, RULES)).isInstanceOfSatisfying(Refused.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.tabId()).isEqualTo("tab_crashed".equals(code) ? "A" : "");
            assertThat(refused.kind()).isEqualTo("chromium_unreachable".equals(code) ? "ECONNREFUSED" : "");
        });
        assertThat(sent).hasSize(1);
    }


    @Test
    @DisplayName("맡는 사이트 거절의 플러그인 번호는 보낸 목록에 있을 때만 돌려준다")
    void connectorIdOnlyFromSentList() {
        service.answerWith("screen.read", "owned_site");

        assertThat(screens.read(TARGET, RULES)).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.connectorId()).isEqualTo("probe"));
        Rules other = new Rules(List.of(new OwnedSite("mail.example", "another")), List.of(), Set.of(), Set.of(), Set.of());
        assertThat(screens.read(TARGET, other)).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.connectorId()).isEmpty());
    }


    @Test
    @DisplayName("서명이 맞아도 약속한 칸이 없거나 모양이 다른 응답은 닿지 못한 것으로 본다")
    void unexpectedShapeIsUnreachable() {
        ObjectNode read = (ObjectNode)ServiceFixtures.responses().path("screen.read").path("body").path("result").deepCopy();
        read.remove("page");
        service.answerResult("screen.read", read);
        assertThat(screens.read(TARGET, RULES)).isInstanceOf(Unreachable.class);

        ObjectNode photo = (ObjectNode)ServiceFixtures.responses().path("screen.screenshot").path("body").path("result").deepCopy();
        photo.put("mimeType", "image/png");
        service.answerResult("screen.screenshot", photo);
        assertThat(screens.screenshot(TARGET, RULES)).isInstanceOf(Unreachable.class);

        ObjectNode tabs = (ObjectNode)ServiceFixtures.responses().path("screen.tabs").path("body").path("result").deepCopy();
        tabs.put("currentTabId", "../etc");
        service.answerResult("screen.tabs", tabs);
        assertThat(screens.tabs(TARGET, List.of())).isInstanceOf(Unreachable.class);

        ObjectNode document = (ObjectNode)ServiceFixtures.responses().path("document.read").path("body").path("result").deepCopy();
        document.put("htmlBase64", "invalid!");
        service.answerResult("document.read", document);
        assertThat(screens.document(TARGET, "https://screen.example/", OWNED)).isInstanceOf(Unreachable.class);
    }


    @Test
    @DisplayName("읽기는 닿지 못하면 준비 확인을 기다렸다가 한 번 다시 보내고 동작은 한 번만 돈다")
    void readResendsOnceAfterRestart() {
        unreachable = 2;

        assertThat(screens.read(TARGET, RULES)).isInstanceOf(Done.class);
        assertThat(sent).extracting(request -> request.uri().getPath())
            .containsExactly("/v1/screen.read", "/v1/ready", "/v1/ready", "/v1/screen.read");
        assertThat(service.served()).containsExactly("/v1/ready", "/v1/screen.read");
    }


    @Test
    @DisplayName("창을 바꾸는 동작은 닿지 못해도 다시 보내지 않는다")
    void windowChangesAreNotResent() {
        unreachable = Integer.MAX_VALUE;

        assertThat(screens.ensure(TARGET, List.of())).isInstanceOf(Unreachable.class);
        assertThat(screens.trim(TARGET, List.of(), 2, Set.of(), true, false)).isInstanceOf(Unreachable.class);
        assertThat(screens.recover(TARGET, "A")).isInstanceOf(Unreachable.class);
        assertThat(screens.openTemporary(TARGET)).isInstanceOf(Unreachable.class);
        assertThat(sent).hasSize(4);
    }


    @Test
    @DisplayName("원격 화면의 조회는 왕복 200ms 마감으로 한 번만 보내고 닿지 못해도 준비 확인을 기다리지 않는다")
    void screenLookupHasShortDeadline() {
        assertThat(screens.tabsForScreen(TARGET, List.of())).isInstanceOfSatisfying(Done.class,
            done -> assertThat(((Tabs)done.value()).currentTabId()).isEqualTo("A"));
        ServiceRequest request = sent.getFirst();
        assertThat(request.timeout()).isEqualTo(Duration.ofMillis(200));
        assertThat(request.headers().get(ServiceSignature.DEADLINE)).isEqualTo("200");
        assertThat(request.headers().get(ServiceSignature.CALLER)).isEqualTo("screen");

        sent.clear();
        unreachable = Integer.MAX_VALUE;
        assertThat(screens.tabsForScreen(TARGET, List.of())).isInstanceOf(Unreachable.class);
        assertThat(sent).hasSize(1);
    }


    @Test
    @DisplayName("창 동작은 견본의 응답을 받아 빈 화면 번호와 임시 탭 번호를 돌려주고 맞추기와 복구는 결과 없이 성공이다")
    void windowOperationsUseSamples() {
        assertThat(screens.ensure(TARGET, List.of())).isEqualTo(new Done<>(new BrowserScreenLink.Tab("A", "https://screen.example/")));
        assertThat(screens.openTemporary(TARGET)).isEqualTo(new Done<>("B"));
        assertThat(screens.trim(TARGET, List.of(), 2, Set.of("G1"), true, false)).isEqualTo(new Done<Void>(null));
        assertThat(screens.recover(TARGET, "A")).isEqualTo(new Done<Void>(null));

        JsonNode trim = service.bodies().get(2);
        assertThat(trim.path("maxAttached").asInt()).isEqualTo(2);
        assertThat(trim.path("guardedTabIds").toString()).isEqualTo("[\"G1\"]");
        assertThat(trim.path("finishing").asBoolean()).isTrue();
        assertThat(service.bodies().get(3).path("tabId").asString()).isEqualTo("A");
        assertThat(sent.get(1).headers().get(ServiceSignature.CALLER)).isEqualTo("login");
        assertThat(sent.get(2).headers().get(ServiceSignature.CALLER)).isEqualTo("system");
    }


    private BrowserServiceScreens screens() {
        BrowserServiceClient client = new BrowserServiceClient(secret, request -> {
            sent.add(request);
            if (unreachable > 0) {
                unreachable--;
                return Optional.empty();
            }
            return Optional.of(service.answer(request));
        }, properties(), clock);
        client.pause = duration -> {
        };
        return new BrowserServiceScreens(client);
    }


    private static LiveProperties<BrowserProperties> properties() {
        return LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30),
            null, null, null));
    }
}
