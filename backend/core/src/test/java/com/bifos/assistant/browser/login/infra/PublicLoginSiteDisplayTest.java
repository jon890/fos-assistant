package com.bifos.assistant.browser.login.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.PublicSiteDisplay;
import com.bifos.assistant.browser.login.domain.SiteDisplayCandidate;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PublicUrlReader;
import com.bifos.assistant.shared.net.SocketCancellation;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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


    @ParameterizedTest(name = "{index}번째 공개 이름")
    @ValueSource(strings = {"서비스 [안내]", "다른 (https://other.example.org) 사이트", "서비스 ＜안내＞", " ㅤ⠀ ",
        "공개 이름 naver.com 로그인", "naver.com. 로그인", "naver.com/login", "kakao.com", "네이버.한국:443/로그인",
        "외부 ｎａｖｅｒ．ｃｏｍ 로그인", "naver\u2024com 로그인", "naver\ufe52com:443",
        "naver\ufe0f.com", "naver\u034f.com", "naver.\u0307com", "naver.\u2800com", "naver. com", "naver\u00b7com", "naver\ua4f8com"})
    @DisplayName("두 곳에서 읽은 값이 같아도 마크다운이나 보이지 않는 글자, 점 모양을 바꾼 다른 도메인을 포함하면 버린다")
    void rejectsUnsafeName(String name) {
        add("/", 200, Map.of("content-type", "text/html"), "<head><meta property='og:site_name' content='" + name + "'></head>");

        assertThat(displays.confirm(SITE, HOST, new SiteDisplayCandidate(name, List.of()), new SocketCancellation()).name()).isNull();
    }


    @Test
    @DisplayName("로그인 호스트와 같은 등록 도메인은 이름에 둘 수 있고 첫 그림이 깨졌으면 다음 PNG를 쓴다")
    void acceptsNextDeclaredIcon() throws IOException {
        add("/", 200, Map.of("content-type", "text/html"), """
            <head>
              <meta property="og:site_name" content="Ｅｘａｍｐｌｅ.com 로그인">
              <link rel="icon" href="/broken.ico"><link rel="icon" href="/public.png">
            </head>
            """);
        add("/broken.ico", 200, Map.of("content-type", "image/x-icon"), "broken");
        var image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        responses.put(ROOT + "/public.png", new PinnedResponse(200, Map.of("content-type", "image/png"), new ByteArrayInputStream(bytes.toByteArray())));

        var shown = displays.confirm(SITE, HOST, new SiteDisplayCandidate("Example.com 로그인", List.of(ROOT + "/broken.ico", ROOT + "/public.png")),
            new SocketCancellation());

        assertThat(shown.name()).isEqualTo("Example.com 로그인");
        assertThat(shown.png()).isNotEmpty();
        var png = ImageIO.read(new ByteArrayInputStream(shown.png()));
        assertThat(png.getWidth()).isEqualTo(64);
        assertThat(png.getHeight()).isEqualTo(64);
        assertThat(requested).containsExactly(ROOT + "/", ROOT + "/broken.ico", ROOT + "/public.png");
    }


    @Test
    @DisplayName("아이콘을 SVG 로만 선언한 사이트는 서버가 바꾼 PNG 를 받고 SVG 원문은 넘기지 않는다")
    void convertsSvgOnlyIcon() throws IOException {
        add("/", 200, Map.of("content-type", "text/html"), "<head><link rel='icon' type='image/svg+xml' href='/favicon.svg'></head>");
        add("/favicon.svg", 200, Map.of("content-type", "image/svg+xml"), """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 16"><rect width="32" height="16" fill="#0050a0"/></svg>
            """);

        var shown = displays.confirm(SITE, HOST, new SiteDisplayCandidate(null, List.of(ROOT + "/favicon.svg")), new SocketCancellation());

        var png = ImageIO.read(new ByteArrayInputStream(shown.png()));
        assertThat(png.getWidth()).isEqualTo(64);
        assertThat(png.getHeight()).isEqualTo(32);
        assertThat(png.getRGB(32, 16)).isEqualTo(0xff0050a0);
        assertThat(requested).containsExactly(ROOT + "/", ROOT + "/favicon.svg");
    }


    @Test
    @DisplayName("SVG 안의 외부 주소는 요청하지 않고 아이콘 없이 남긴다")
    void neverRequestsAddressInsideSvg() {
        add("/", 200, Map.of("content-type", "text/html"), "<head><link rel='icon' href='/favicon.svg'></head>");
        add("/favicon.svg", 200, Map.of("content-type", "image/svg+xml"), """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16"><rect width="16" height="16"/><image href="https://other.example.org/a.png"/></svg>
            """);

        var shown = displays.confirm(SITE, HOST, new SiteDisplayCandidate(null, List.of(ROOT + "/favicon.svg")), new SocketCancellation());

        assertThat(shown.png()).isNull();
        assertThat(lookedUp).containsOnly(HOST);
        assertThat(requested).containsExactly(ROOT + "/", ROOT + "/favicon.svg");
    }


    @Test
    @DisplayName("이름표의 이름을 그 도메인이 아닌 사이트가 쓰면 버리고, 그 도메인과 이름표에 없는 이름은 남긴다")
    void dropsLabelUsedByAnotherSite() {
        assertThat(confirm("example.com", "id.example.com", "네이버").name()).isNull();
        assertThat(confirm("example.com", "id.example.com", "카카오").name()).isNull();
        assertThat(confirm("example.com", "id.example.com", "Google").name()).isNull();
        assertThat(confirm("naver.com", "nid.naver.com", "네이버").name()).isEqualTo("네이버");
        assertThat(confirm("wanted.co.kr", "id.wanted.co.kr", "원티드").name()).isEqualTo("원티드");
        assertThat(confirm("google.com", "accounts.google.com", "Google").name()).isEqualTo("Google");
        assertThat(confirm("example.com", "id.example.com", "Example").name()).isEqualTo("Example");
    }


    private PublicSiteDisplay confirm(String site, String host, String name) {
        String root = "https://" + host + "/";
        responses.put(root, new PinnedResponse(200, Map.of("content-type", "text/html"),
            new ByteArrayInputStream(("<head><meta property='og:site_name' content='" + name + "'></head>").getBytes(StandardCharsets.UTF_8))));
        return displays.confirm(site, host, new SiteDisplayCandidate(name, List.of()), new SocketCancellation());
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
            assertThat(request.headers()).containsEntry("Accept-Encoding", "identity");
            return responses.get(uri.toString());
        }, policy);
    }
}
