package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SiteIconSvgTest {

    private static final String RED = "<rect width='16' height='16' fill='red'/>";


    @Test
    @DisplayName("정상 SVG 는 비율을 지킨 최대 64픽셀의 투명 배경 PNG 가 된다")
    void convertsShapes() throws IOException {
        BufferedImage image = converted("""
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd">
            <!-- 그리기 도구가 남긴 주석 -->
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="100%" height="100%" viewBox="0 0 512 256">
              <title>기관</title>
              <metadata><r:RDF xmlns:r="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><r:li resource="https://example.org"/></r:RDF></metadata>
              <style>.blue{fill:#0000ff}</style>
              <defs><rect id="box" width="128" height="256"/>
                <linearGradient id="fade"><stop offset="0" stop-color="#00ff00"/><stop offset="1" stop-color="#00ff00"/></linearGradient>
                <clipPath id="half"><rect x="256" width="128" height="128"/></clipPath></defs>
              <use xlink:href="#box" class="blue"/>
              <path d="M128 0h128v256h-128z" style="fill:url(#fade)"/>
              <circle cx="320" cy="128" r="1000" fill="red" clip-path="url(#half)"/>
            </svg>
            """);

        assertThat(image.getWidth()).isEqualTo(64);
        assertThat(image.getHeight()).isEqualTo(32);
        assertThat(image.getRGB(8, 16)).isEqualTo(0xff0000ff);
        assertThat(image.getRGB(24, 16)).isEqualTo(0xff00ff00);
        assertThat(image.getRGB(40, 8)).isEqualTo(0xffff0000);
        assertThat(image.getRGB(40, 24) >>> 24).isZero();
        assertThat(image.getRGB(60, 16) >>> 24).isZero();
    }


    @Test
    @DisplayName("viewBox 없이 가로와 세로만 적은 SVG 도 바꾼다")
    void convertsWithoutViewBox() throws IOException {
        BufferedImage image = converted("<svg xmlns='http://www.w3.org/2000/svg' width='16' height='16'>" + RED + "</svg>");

        assertThat(image.getWidth()).isEqualTo(64);
        assertThat(image.getRGB(32, 32)).isEqualTo(0xffff0000);
    }


    static Stream<Arguments> externalReferences() {
        return Stream.of(
            Arguments.of("그림", "<image href='%s/a.png' width='16' height='16'/>"),
            Arguments.of("옛 이름의 그림", "<image xlink:href='%s/a.png' width='16' height='16'/>"),
            Arguments.of("다른 문서의 도형", "<use href='%s/a.svg#x'/>"),
            Arguments.of("다른 문서의 그러데이션", "<linearGradient id='g' xlink:href='%s/a.svg#x'/>"),
            Arguments.of("칠", "<rect width='16' height='16' fill='url(%s/a.svg#x)'/>"),
            Arguments.of("style 속성", "<rect width='16' height='16' style='fill: URL( \"%s/a.svg#x\" )'/>"),
            Arguments.of("스타일시트 가져오기", "<style>@import '%s/a.css';</style>"),
            Arguments.of("글꼴", "<style>@font-face{font-family:a;src:url(%s/a.woff)}</style>"),
            Arguments.of("스타일시트의 칠", "<style>rect{fill:url(%s/a.svg#x)}</style>"),
            Arguments.of("이스케이프로 감춘 주소", "<style>rect{fill:u\\72l(%s/a.svg#x)}</style>"),
            Arguments.of("나눠 적은 스타일시트", "<style>rect{fill:ur<!-- -->l(%s/a.svg#x)}</style>"),
            Arguments.of("HTML 끼우기", "<foreignObject><img xmlns='http://www.w3.org/1999/xhtml' src='%s/a.png'/></foreignObject>"),
            Arguments.of("필터 그림", "<filter id='f'><feImage href='%s/a.png'/></filter>"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("externalReferences")
    @DisplayName("외부 주소나 파일을 가리키는 SVG 는 아무것도 읽지 않고 버린다")
    void neverReadsExternalReference(String name, String element, @TempDir Path directory) throws IOException {
        Path file = Files.createDirectory(directory.resolve("local"));
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            String address = "http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort();
            assertThat(convert(svg(RED + element.formatted(address)))).isEmpty();
            assertThat(convert(svg(RED + element.formatted(file.toUri())))).isEmpty();
        } finally {
            server.stop(0);
        }
        assertThat(requests).hasValue(0);
    }


    static Stream<Arguments> unsupported() {
        return Stream.of(
            Arguments.of("스크립트", "<script>alert(1)</script>"),
            Arguments.of("글자", "<text y='8'>글</text>"),
            Arguments.of("움직임", "<animate attributeName='x' from='0' to='9' dur='1s'/>"),
            Arguments.of("필터", "<filter id='f'><feGaussianBlur stdDeviation='9'/></filter>"),
            Arguments.of("되풀이 무늬", "<pattern id='p' width='1' height='1'><rect width='1' height='1'/></pattern>"),
            Arguments.of("묻은 그림", "<image href='data:image/png;base64,AAAA'/>"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("unsupported")
    @DisplayName("허용하지 않은 요소가 든 SVG 는 일부만 그리지 않고 버린다")
    void rejectsUnsupportedElement(String name, String element) {
        assertThat(convert(svg(RED + element))).isEmpty();
    }


    @Test
    @DisplayName("엔티티를 부풀린 XML 과 외부 엔티티는 풀지 않고 바로 버린다")
    void rejectsEntityExpansion() {
        var entities = new StringBuilder("<!ENTITY a0 'aaaaaaaaaa'>");
        for (int i = 1; i < 12; i++) {
            entities.append("<!ENTITY a").append(i).append(" '").append(("&a" + (i - 1) + ";").repeat(10)).append("'>");
        }
        String root = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 16 16'>" + RED;

        withinTwoSeconds("<!DOCTYPE svg [" + entities + "]>" + root + "<title>&a11;</title></svg>");
        withinTwoSeconds("<!DOCTYPE svg [" + entities + "]>" + root + "<g id='&a11;'/></svg>");
        withinTwoSeconds("<!DOCTYPE svg [<!ENTITY f SYSTEM 'file:///etc/hostname'>]>" + root + "<title>&f;</title></svg>");
        withinTwoSeconds("<!DOCTYPE svg [<!ENTITY % d SYSTEM 'http://127.0.0.1:1/d'> %d;]>" + root + "</svg>");
        withinTwoSeconds("<!DOCTYPE svg [<!ENTITY a 'b'>]>" + root + "</svg>");
    }


    @Test
    @DisplayName("요소 수, 깊이, 크기, 좌표, 다시 쓰기의 상한을 넘으면 버린다")
    void rejectsOversizedDocuments() {
        assertThat(convert(svg("<g/>".repeat(400) + RED))).isPresent();
        assertThat(convert(svg("<g/>".repeat(600) + RED))).isEmpty();
        assertThat(convert(svg("<g>".repeat(50) + RED + "</g>".repeat(50)))).isEmpty();
        assertThat(convert("<svg xmlns='http://www.w3.org/2000/svg' width='1000000' height='1000000'>" + RED + "</svg>")).isEmpty();
        assertThat(convert("<svg xmlns='http://www.w3.org/2000/svg' width='1e9' height='1e9' viewBox='0 0 16 16'>" + RED + "</svg>")).isEmpty();
        assertThat(convert("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 1e30 1e30'>" + RED + "</svg>")).isEmpty();
        assertThat(convert("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 0 16'>" + RED + "</svg>")).isEmpty();
        withinTwoSeconds(svg(RED + "<path d='M0 0C1e30 1e30 -1e30 1e30 16 16'/>"));
        withinTwoSeconds(svg(RED + "<path transform='scale(1e9)' d='M0 0C9 9 -9 9 16 16'/>"));
        withinTwoSeconds(svg(RED + "<path d='M0 0h16' stroke='red' stroke-width='1e20'/>"));
        withinTwoSeconds(svg(RED + "<path d='M0 0h16' stroke='red' stroke-dasharray='1e-7'/>"));
        withinTwoSeconds(svg(RED + "<style>path{vector-effect:non-scaling-stroke;stroke:red;stroke-dasharray:1e-7}</style><path d='M0 0h16'/>"));
        withinTwoSeconds(svg(RED + "<g id='a'><use href='#a'/></g>"));
        withinTwoSeconds(svg(RED + "<clipPath id='c'><path d='M0 0" + "L16 16L0 9".repeat(6_000) + "'/></clipPath><rect width='9' height='9' clip-path='url(#c)'/>"));
        var chain = new StringBuilder(RED + "<g id='u0'>" + RED + "</g>");
        for (int i = 1; i < 12; i++) {
            chain.append("<g id='u").append(i).append("'>").append(("<use href='#u" + (i - 1) + "'/>").repeat(20)).append("</g>");
        }
        withinTwoSeconds(svg(chain.toString()));
    }


    @Test
    @DisplayName("길게 그려야 하는 SVG 는 정한 시간 안에 멈춘다")
    void stopsAtDeadline() {
        String path = "<path id='p' stroke='red' d='M0 0" + "C99 0 0 99 9 9".repeat(7_000) + "'/>";

        withinSeconds(3, svg(path + "<use href='#p'/>".repeat(450)));
    }


    @Test
    @DisplayName("멈춘 작업에서는 SVG 를 바꾸지 않는다")
    void stopsWhenInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThat(convert(svg(RED))).isEmpty();
        } finally {
            Thread.interrupted();
        }
    }


    @Test
    @DisplayName("깨졌거나 아무것도 그리지 않는 SVG, SVG 가 아닌 글은 버린다")
    void rejectsBrokenDocuments() {
        String valid = svg(RED);
        assertThat(convert(valid)).isPresent();
        assertThat(convert(valid.substring(0, valid.length() - 8))).isEmpty();
        assertThat(convert(valid + "<svg/>")).isEmpty();
        assertThat(convert("<svg")).isEmpty();
        assertThat(convert("<html><body>404</body></html>")).isEmpty();
        assertThat(convert(svg("<title>빈 그림</title>"))).isEmpty();
        assertThat(convert(valid + " ".repeat(SiteIconPng.MAX_INPUT_BYTES))).isEmpty();
    }


    private static void withinTwoSeconds(String svg) {
        withinSeconds(2, svg);
    }


    private static void withinSeconds(int seconds, String svg) {
        long started = System.nanoTime();
        assertThat(convert(svg)).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(seconds));
    }


    private static String svg(String content) {
        return "<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' viewBox='0 0 16 16'>" + content + "</svg>";
    }


    private static Optional<byte[]> convert(String svg) {
        return SiteIconPng.convert(svg.getBytes(StandardCharsets.UTF_8));
    }


    private static BufferedImage converted(String svg) throws IOException {
        byte[] png = convert(svg).orElseThrow();
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        return ImageIO.read(new ByteArrayInputStream(png));
    }
}
