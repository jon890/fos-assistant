package com.bifos.assistant.browser.login.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.SiteDisplayCandidate;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PublicUrlReader;
import com.bifos.assistant.shared.net.SocketCancellation;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PublicLoginSiteDisplayTest {

    private static final String HOST = "id.example.com";
    private static final String SITE = "example.com";
    private static final String ROOT = "https://" + HOST;
    private final List<String> lookedUp = new ArrayList<>();
    private final List<String> requested = new ArrayList<>();
    private final Map<String, PinnedResponse> responses = new HashMap<>();
    private final PublicLoginSiteDisplay displays = new PublicLoginSiteDisplay(reader(3), reader(0), Clock.systemUTC());


    @Test
    @DisplayName("같은 로그인 호스트의 공개 머리에서 확인한 이름만 보이고 선언에 없는 그림은 요청하지 않는다")
    void confirmsNameAndRejectsUndeclaredIcon() {
        add("/", 308, Map.of("location", "/login"), "");
        add("/login", 200, Map.of("content-type", "text/html; charset=utf-8"), """
            <head>
              <!-- <meta property="og:site_name" content="다른 이름"> -->
              <meta property="og:site_name" content="공개  이름">
              <link rel="icon" href="/favicon.png">
            </head>
            <body><link rel="icon" href="/private.png"></body>
            """);
        var shown = displays.confirm(SITE, HOST, new SiteDisplayCandidate("공개 이름", List.of(ROOT + "/private.png")), new SocketCancellation());

        assertThat(shown.name()).isEqualTo("공개 이름");
        assertThat(shown.png()).isNull();
        assertThat(requested).containsExactly(ROOT + "/", ROOT + "/login");
    }


    @Test
    @DisplayName("등록 도메인이 같아도 다른 로그인 호스트로 넘어가는 문서는 주소를 조회하지 않는다")
    void rejectsOtherHostBeforeDns() {
        add("/", 302, Map.of("location", "https://other.example.com/login"), "");
        var shown = displays.confirm(SITE, HOST, new SiteDisplayCandidate("이름", List.of()), new SocketCancellation());

        assertThat(shown.name()).isNull();
        assertThat(lookedUp).containsExactly(HOST);
    }


    @Test
    @DisplayName("접근 제한 응답 뒤에는 같은 사이트를 바로 다시 요청하지 않는다")
    void skipsSiteAfterRateLimit() {
        add("/", 429, Map.of(), "");
        var candidate = new SiteDisplayCandidate("이름", List.of());
        displays.confirm(SITE, HOST, candidate, new SocketCancellation());
        displays.confirm(SITE, HOST, candidate, new SocketCancellation());

        assertThat(requested).containsExactly(ROOT + "/");
    }


    private void add(String route, int status, Map<String, String> headers, String body) {
        responses.put(ROOT + route, new PinnedResponse(status, headers, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))));
    }


    private PublicUrlReader reader(int redirectLimit) {
        var policy = new PublicUrlReader.Policy(List.of(), List.of(), false, false, redirectLimit,
            Duration.ofSeconds(1), Duration.ofSeconds(1), 4_096);
        return new PublicUrlReader(host -> {
            lookedUp.add(host);
            return new InetAddress[] {InetAddress.getByAddress(new byte[] {93, (byte)184, (byte)216, 34})};
        }, (address, host, request, cancellation) -> {
            URI uri = request.source();
            requested.add(uri.toString());
            assertThat(request.headers().keySet()).doesNotContain("Cookie", "Authorization", "Referer");
            return responses.get(uri.toString());
        }, policy);
    }
}
