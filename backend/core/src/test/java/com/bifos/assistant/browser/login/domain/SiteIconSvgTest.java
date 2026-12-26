package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.renderer.NullPlatformSupport;
import com.github.weisj.jsvg.renderer.output.Output;
import com.github.weisj.jsvg.view.ViewBox;
import com.sun.net.httpserver.HttpServer;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.XMLEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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
              <defs><rect id="box" width="128" height="256"/>
                <linearGradient id="fade"><stop offset="0" stop-color="#00ff00"/><stop offset="1" stop-color="#00ff00"/></linearGradient></defs>
              <use xlink:href="#box" style="fill: #0000ff; stroke:none;"/>
              <path d="M128 0h128v256h-128z" style="fill:url(#fade)"/>
              <circle cx="320" cy="64" r="48" fill="red" clip-rule="evenodd"/>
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

        rejectsBeforeLibrary("<!DOCTYPE svg [" + entities + "]>" + root + "<title>&a11;</title></svg>");
        rejectsBeforeLibrary("<!DOCTYPE svg [" + entities + "]>" + root + "<g id='&a11;'/></svg>");
        rejectsBeforeLibrary("<!DOCTYPE svg [<!ENTITY f SYSTEM 'file:///etc/hostname'>]>" + root + "<title>&f;</title></svg>");
        rejectsBeforeLibrary("<!DOCTYPE svg [<!ENTITY % d SYSTEM 'http://127.0.0.1:1/d'> %d;]>" + root + "</svg>");
        rejectsBeforeLibrary("<!DOCTYPE svg [<!ENTITY a 'b'>]>" + root + "</svg>");
    }


    static Stream<Arguments> styleSheets() {
        return Stream.of(
            Arguments.of("선택자, 선언, class 낱말을 2,000번씩 되풀이", "<style>" + ".a,".repeat(2_000) + ".a{" + "a:b;".repeat(2_000)
                + "}</style><rect width='16' height='16' class='" + "a ".repeat(2_000) + "'/>"),
            Arguments.of("선택자, 선언, class 낱말을 14,000번씩 되풀이", "<style>" + ".a,".repeat(14_000) + ".a{" + "a:b;".repeat(14_000)
                + "}</style><rect width='16' height='16' class='" + "a ".repeat(14_000) + "'/>"),
            Arguments.of("도형 선언", RED + "<style>#p{d:M0 0h16v16z}</style><path id='p'/>"),
            Arguments.of("자르기 선언", RED + "<style>rect{clip-path:url(#c)}</style>"),
            Arguments.of("외부 주소의 href 선언", "<style>use{href:https://example.org/a.svg#x}</style>" + RED + "<use/>"),
            Arguments.of("같은 문서의 href 선언", "<style>#u{href:#c}</style><g id='c'>" + RED + "</g><use id='u'/>"),
            Arguments.of("대문자 이름", RED + "<STYLE>rect{fill:blue}</STYLE>"),
            Arguments.of("이름공간 접두어", RED + "<s:style xmlns:s='http://www.w3.org/2000/svg'>rect{fill:blue}</s:style>"),
            Arguments.of("다른 요소 안", RED + "<defs><g><style>rect{fill:blue}</style></g></defs>"),
            Arguments.of("CDATA 와 주석", RED + "<style><![CDATA[re/**/ct{fill:blue}]]></style>"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("styleSheets")
    @DisplayName("스타일시트가 든 SVG 는 라이브러리에 넘기지 않고 바로 버린다")
    void rejectsStyleSheet(String name, String content) {
        rejectsBeforeLibrary(svg(content));
    }


    static Stream<Arguments> clips() {
        String use = "<rect width='16' height='16' fill='red' clip-path='url(#c)'/>";
        var circles = new StringBuilder();
        for (int i = 0; i < 240; i++) {
            circles.append("<circle cx='").append(i % 16).append("' cy='").append(i / 16).append("' r='3'/>");
        }
        var curves = new StringBuilder("M0 0");
        for (int i = 0; i < 250; i++) {
            curves.append('S').append(i * 7 % 16).append(' ').append(i * 5 % 16).append(' ').append(i * 3 % 16).append(' ').append(i * 11 % 16);
        }
        return Stream.of(
            Arguments.of("작은 원 240개", "<clipPath id='c'>" + circles + "</clipPath>" + use),
            Arguments.of("S 곡선 250개", "<clipPath id='c'><path d='" + curves + "'/></clipPath>" + use),
            Arguments.of("쓰지 않는 자르기 요소", RED + "<defs><clipPath id='c'><rect width='9' height='9'/></clipPath></defs>"),
            Arguments.of("대문자 요소", RED + "<CLIPPATH id='c'/>"),
            Arguments.of("이름공간 접두어", RED + "<s:clipPath xmlns:s='http://www.w3.org/2000/svg' id='c'/>"),
            Arguments.of("자르기 속성만", use),
            Arguments.of("묶음의 자르기 속성", "<g clip-path='url(#c)'>" + RED + "</g>"),
            Arguments.of("대문자 속성", "<g CLIP-PATH='none'>" + RED + "</g>"),
            Arguments.of("style 속성의 자르기 선언", "<rect width='16' height='16' style='fill:red;clip-path:url(#c)'/>"),
            Arguments.of("중첩한 svg", "<svg width='9' height='9' overflow='hidden'>" + RED + "</svg>"),
            Arguments.of("화살촉", "<marker id='c'>" + RED + "</marker><path d='M0 0h9' marker-end='url(#c)'/>"),
            Arguments.of("가리개", "<mask id='c'>" + RED + "</mask>" + RED));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("clips")
    @DisplayName("도형을 자르는 요소나 속성이 든 SVG 는 라이브러리에 넘기지 않고 바로 버린다")
    void rejectsClip(String name, String content) {
        rejectsBeforeLibrary(svg(content));
    }


    static Stream<Arguments> styleDeclarations() {
        return Stream.of(
            Arguments.of("도형", "d:M0 0h16v16z"),
            Arguments.of("주소", "href:#a"),
            Arguments.of("외부 주소", "href:https://example.org/a.svg#x"),
            Arguments.of("허용한 선언 뒤의 도형", "fill:red;d:M0 0h16v16z"),
            Arguments.of("대문자 이름", "FILL:red"),
            Arguments.of("주석 뒤의 도형", "/*;*/d:M0 0h16v16z"),
            Arguments.of("주석으로 나눈 이름", "fill/**/:red"),
            Arguments.of("값에 숨긴 주석", "fill:red/*;opacity:1*/"),
            Arguments.of("이스케이프", "\\64:M0 0h16v16z"),
            Arguments.of("중첩", "fill:red;&amp;{d:M0 0h16v16z}"),
            Arguments.of("가져오기", "@import '#a'"),
            Arguments.of("변환", "transform:scale(2)"),
            Arguments.of("자르기", "clip-path:url(#c)"),
            Arguments.of("획 모양", "vector-effect:non-scaling-stroke"),
            Arguments.of("이름 없는 선언", ":red"),
            Arguments.of("값 없는 선언", "fill"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("styleDeclarations")
    @DisplayName("style 속성에 색, 투명도, 획이 아닌 선언이 있으면 버린다")
    void rejectsStyleDeclaration(String name, String style) {
        assertThat(convert(svg(RED + "<path d='M0 0h9v9z' style='fill:red;stroke-width:2'/>"))).isPresent();
        assertThat(convert(svg(RED + "<path d='M0 0h9v9z' style=\"" + style + "\"/>"))).isEmpty();
    }


    @Test
    @DisplayName("style 속성에 받는 선언을 수만 번 되풀이해도 바꾼다")
    void readsRepeatedDeclarations() {
        assertThat(convert(svg("<rect width='16' height='16' style='" + "fill:red;".repeat(14_000) + "'/>"))).isPresent();
    }


    @Test
    @DisplayName("UTF-8 이 아닌 SVG 는 엔티티를 선언했는지와 상관없이 버린다")
    void rejectsOtherEncodings() {
        String entity = "<!DOCTYPE svg [<!ENTITY a 'b'>]>";
        for (Charset charset : List.of(StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE, StandardCharsets.UTF_16)) {
            String declaration = "<?xml version='1.0' encoding='" + charset.name() + "'?>";
            rejectsBeforeLibrary((declaration + svg(RED)).getBytes(charset));
            rejectsBeforeLibrary((declaration + entity + svg(RED)).getBytes(charset));
        }
        rejectsBeforeLibrary(("<?xml version='1.0' encoding='EUC-KR'?>" + svg("<title>정부</title>" + RED)).getBytes(Charset.forName("EUC-KR")));
        assertThat(convert("\ufeff<?xml version='1.0' encoding='UTF-8'?>" + svg("<title>정부</title>" + RED))).isPresent();
    }


    static Stream<String> brokenPaths() {
        return Stream.of("M0 0z5", "M0 0Z 5", "M0 0z,-1", "M0 0z.", "M0 0z,", "M0 0zz-", "M0 0h9z 1 1", "5", "z", "L1 1", "none", ",M0 0",
            "M", "M0", "M0 0 1", "M0 0L", "M0 0L1", "M0 0L1 1 1", "M0 0h", "M0 0C1 1 1 1 1", "M0 0S1 1 1", "M0 0Q1 1 1", "M0 0T1", "M0 0A9 9 0 1 1 1",
            "M0 0A9 9 0 2 1 9 9", "M0 0A9 9 0 1.0 1 9 9", "M0 0A9 9 0 -1 1 9 9", "M0 0LNaN 1", "M0 0L1e999 1", "M0 0L-1e999 1", "M0 0LInfinity 1",
            "M0 0L1e 1", "M0 0L1e+ 1", "M0 0L1. 1", "M0 0L00 1", "M0 0L0x1p3 1", "M0 0L1f 1", "M0 0L1,,1", "M0 0L1 1,", "M0 0L,1 1", "M0 0L+-1 1",
            "M0 0L--1 1", "M0 0L.-1 1", "M0 0L. 1", "M0 0L- 1", "M0 0B1 1", "M0 0 ; L1 1", "M0 0L" + "1".repeat(40) + " 1", "M0 0" + "z".repeat(10_001),
            "M0 0L" + "1 ".repeat(30_000));
    }


    @ParameterizedTest(name = "{index}")
    @MethodSource("brokenPaths")
    @DisplayName("문법에 맞지 않는 path 는 라이브러리에 넘기지 않고 바로 버린다")
    void rejectsBrokenPath(String path) {
        rejectsBeforeLibrary(svg(RED + "<path d='" + path + "'/>"));
    }


    static Stream<Arguments> brokenValues() {
        return Stream.of(
            Arguments.of("points", "1 1 1"), Arguments.of("points", "1 1z"), Arguments.of("points", "1,,1"), Arguments.of("points", "NaN 1"),
            Arguments.of("points", "8 8-0 16"), Arguments.of("points", "1.5.5"),
            Arguments.of("transform", "scale(1"), Arguments.of("transform", "scale"), Arguments.of("transform", "scale()"),
            Arguments.of("transform", "scale(1 1 1)"), Arguments.of("transform", "matrix(1 0 0 1)"), Arguments.of("transform", "rotate(1 1)"),
            Arguments.of("transform", "spin(1)"), Arguments.of("transform", "scale(1),"), Arguments.of("transform", "scale(1))"),
            Arguments.of("transform", "scale(1e999)"), Arguments.of("transform", "translate(1px)"), Arguments.of("gradientTransform", "scale(z)"),
            Arguments.of("x", ""), Arguments.of("x", "1 1"), Arguments.of("x", "1vw"), Arguments.of("x", "calc(1px)"), Arguments.of("x", "NaN"),
            Arguments.of("width", "-1"), Arguments.of("r", "1e7"), Arguments.of("offset", "-1"), Arguments.of("opacity", "1px"),
            Arguments.of("style", "fill:red;;stroke:none"),
            Arguments.of("style", ";fill:red"), Arguments.of("style", "fill:red; ;"), Arguments.of("fill", "rebeccapurple"),
            Arguments.of("fill", "inherit"), Arguments.of("stop-color", "none"), Arguments.of("stop-color", "currentColor"),
            Arguments.of("fill", "rgb(1,2,3,.5)"), Arguments.of("fill", "rgba(1,2,3)"), Arguments.of("fill", "#12"), Arguments.of("fill", "#12345"), Arguments.of("fill", "#ggg"), Arguments.of("fill", "rgb(1,2)"),
            Arguments.of("fill", "rgb(1,2,3"), Arguments.of("fill", "rgb(1,2,3)1"), Arguments.of("fill", "rgb(1,2,3,4,5)"),
            Arguments.of("fill", "url(#a"), Arguments.of("fill", "url(#)"), Arguments.of("fill", "url(#a) red"), Arguments.of("fill", "url(a)"),
            Arguments.of("href", "#"), Arguments.of("href", "a#b"), Arguments.of("href", "#a b"), Arguments.of("stroke-width", "-1"),
            Arguments.of("stroke-miterlimit", "0"), Arguments.of("stroke-dasharray", "1 1"), Arguments.of("preserveAspectRatio", "xMid"),
            Arguments.of("pathLength", "1"), Arguments.of("path", "z5"), Arguments.of("overflow", "hidden"), Arguments.of("onload", "a()"));
    }


    @ParameterizedTest(name = "{0}=\"{1}\"")
    @MethodSource("brokenValues")
    @DisplayName("문법에 맞지 않는 값과 모르는 속성은 라이브러리에 넘기지 않고 바로 버린다")
    void rejectsBrokenValue(String name, String value) {
        rejectsBeforeLibrary(svg(RED + "<rect " + name + "='" + value + "'/>"));
    }


    @Test
    @DisplayName("띄어 쓴 points 와 마지막 구분자가 있는 style, 대소문자를 섞은 색 이름은 적힌 대로 그린다")
    void drawsAcceptedValues() throws IOException {
        BufferedImage image = converted(svg("<polygon points='8 8 -0,16 16 16' fill='SteelBlue'/><rect width='16' height='4' style='fill:red; stroke:none; '/>"));

        assertThat(image.getRGB(32, 8)).isEqualTo(0xffff0000);
        assertThat(image.getRGB(32, 56)).isEqualTo(0xff4682b4);
        assertThat(image.getRGB(4, 36) >>> 24).isZero();
    }


    @Test
    @DisplayName("다른 주소에 xlink 접두어를 붙인 href 는 라이브러리에 넘기지 않고 버린다")
    void rejectsDisguisedLink() {
        rejectsBeforeLibrary(svg(RED + "<use xmlns:xlink='https://example.org/other' xlink:href='https://example.org/a.svg#x'/>"));
    }


    static Stream<Arguments> foreignContent() {
        String blue = "M0 0h16v16H0z";
        return Stream.of(
            Arguments.of("끝나지 않는 path 요소", "<x:path d='M0 0z5'/>"),
            Arguments.of("그릴 수 있는 path 요소", "<x:path d='" + blue + "' fill='blue'/>"),
            Arguments.of("스타일시트 요소", "<x:style>rect{fill:blue}</x:style>"),
            Arguments.of("자르기 요소", "<x:clipPath id='c'><x:path d='M0 0z5'/></x:clipPath>"),
            Arguments.of("요소 안의 이름공간 없는 path", "<x:g><path xmlns='' d='M0 0z5'/><path xmlns='' d='" + blue + "' fill='blue'/></x:g>"),
            Arguments.of("요소 안의 SVG path", "<x:g><x:g/><path d='M0 0z5'/><path d='" + blue + "' fill='blue'/></x:g>"),
            Arguments.of("기본 이름공간을 바꾼 path", "<path xmlns='urn:a' d='M0 0z5'/>"),
            Arguments.of("path 의 끝나지 않는 속성", "<path x:d='M0 0z5'/>"),
            Arguments.of("path 의 그릴 수 있는 속성", "<path x:d='" + blue + "' fill='blue'/>"),
            Arguments.of("그리는 path 에 덧붙인 속성", "<path d='" + blue + "' fill='red' x:d='M0 0z5' x:fill='blue' x:style='fill:blue' x:transform='scale('/>"),
            Arguments.of("편집기 메타데이터",
                "<x:namedview pagecolor='#ffffff' x:zoom='1.5'><x:grid type='xygrid'/></x:namedview><g x:groupmode='layer' x:label='레이어 1'/>"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("foreignContent")
    @Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("다른 이름공간의 요소와 속성은 라이브러리에 넘기지 않고, 나머지 그림만 멈추지 않고 그린다")
    void dropsForeignContent(String name, String content) throws Exception {
        String document = svg("<g xmlns:x='urn:a'>" + RED + content + "</g>");

        BufferedImage image = converted(document);

        assertThat(image.getRGB(0, 0, 64, 64, null, 0, 64)).containsOnly(0xffff0000);
        for (XMLEvent event : SiteIconSvg.checked(document.getBytes(StandardCharsets.UTF_8), new SiteIconSvg.Deadline(() -> 0, 1))) {
            assertThat(event.isCharacters()).isFalse();
            if (event.isStartElement()) {
                assertThat(event.asStartElement().getName().getNamespaceURI()).isEqualTo("http://www.w3.org/2000/svg");
                event.asStartElement().getAttributes().forEachRemaining(attribute -> assertThat(attribute.getName().getNamespaceURI()).isEmpty());
            }
        }
    }


    @Test
    @DisplayName("그리기 도구가 흔히 쓰는 값과 붙여 적은 path 는 바꾼다")
    void convertsCommonValues() throws IOException {
        BufferedImage image = converted("""
            <svg version="1.1" id="레이어_1" xmlns="http://www.w3.org/2000/svg" xmlns:i="https://example.org/tool" i:label="a b" x="0px" y="0px"
              viewBox="0 0 16 16" style="enable-background:new 0 0 16 16;" xml:space="preserve" preserveAspectRatio="xMidYMid meet" aria-hidden="true">
              <defs><radialGradient id="g" cx="50%" cy=".5" r="5e-1" gradientUnits="objectBoundingBox" gradientTransform="translate(0-0) rotate(0 .5 .5)">
                <stop offset="0%" style="stop-color:#00F;stop-opacity:1"/><stop offset="1" stop-color="rgb(0, 0, 255)"/></radialGradient></defs>
              <path d="M0,0h8v8H0zm8 0l8-0 0,8h-8z" fill="rgb(100%,0%,0%)" stroke-linejoin="round"/>
              <path d="m.5.5-.5-.5M0 8v8h8V8c-1-0-2 0-3 0s-1 0-2 0q-1 0-2 0t-1 0Z" fill="url(#g)" fill-rule="evenodd"/>
              <path d="M12 9a3 3 0 11-.1 0z" transform="matrix(1,0,0,1,0,0)" style="fill:currentColor;display:inline"/>
              <polygon points="8,8 9,8 9,9 8,9"/>
            </svg>
            """);

        assertThat(image.getRGB(16, 16)).isEqualTo(0xffff0000);
        assertThat(image.getRGB(16, 48)).isEqualTo(0xff0000ff);
        assertThat(image.getRGB(48, 48)).isEqualTo(0xff000000);
        assertThat(image.getRGB(62, 62) >>> 24).isZero();
    }


    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("무작위로 바꾼 SVG 를 넣어도 멈추거나 메모리가 모자라지 않는다")
    void survivesMutatedDocuments() {
        var random = new Random(20261225);
        for (int i = 0; i < 500; i++) {
            convert(mutated(random));
        }
    }


    /** 문법에 맞는 값으로 문서를 만들고 절반은 글자 몇 개를 바꾼다. 그대로 둔 문서는 라이브러리까지 간다. */
    static String mutated(Random random) {
        var content = new StringBuilder("<linearGradient id='g'><stop offset='" + number(random) + "' stop-color='red'/><stop offset='1'/></linearGradient>");
        for (int i = 1 + random.nextInt(4); i > 0; i--) {
            var path = new StringBuilder("M0 0");
            for (int j = random.nextInt(12); j > 0; j--) {
                int command = random.nextInt(10);
                path.append(random.nextBoolean() ? "MLHVCSQTAZ".charAt(command) : "mlhvcsqtaz".charAt(command));
                for (int k = new int[] {2, 2, 1, 1, 6, 4, 4, 2, 7, 0}[command], argument = 0; argument < k; argument++) {
                    path.append(argument > 0 ? " " : "").append(k == 7 && (argument == 3 || argument == 4) ? "" + random.nextInt(2) : number(random));
                }
            }
            content.append("<path d='").append(path).append("' transform='rotate(").append(number(random)).append(")' style='stroke:url(#g);stroke-width:")
                .append(random.nextInt(9)).append("'/><polygon points='").append(number(random)).append(' ').append(number(random))
                .append(" 9 9 1 7' fill='#").append(100 + random.nextInt(900)).append("'/>");
        }
        var document = new StringBuilder(svg(content.toString()));
        String letters = "0159.,-+eEzZmMaAcL ()#%;:'\"<>/\n";
        for (int i = random.nextInt(2) * (1 + random.nextInt(3)); i > 0; i--) {
            int at = random.nextInt(document.length());
            String letter = String.valueOf(letters.charAt(random.nextInt(letters.length())));
            document.replace(at, Math.min(document.length(), at + random.nextInt(2)), random.nextInt(4) == 0 ? "" : letter);
        }
        return document.toString();
    }


    private static String number(Random random) {
        return switch (random.nextInt(5)) {
            case 0 -> "" + random.nextInt(20);
            case 1 -> "-" + random.nextInt(20);
            case 2 -> "." + random.nextInt(1_000);
            case 3 -> random.nextInt(9) + "e-" + random.nextInt(9);
            default -> "" + random.nextInt(1_600) / 100.0;
        };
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
        rejectsBeforeLibrary(svg(RED + "<path d='M0 0C1e30 1e30 -1e30 1e30 16 16'/>"));
        rejectsBeforeLibrary(svg(RED + "<path transform='scale(1e9)' d='M0 0C9 9 -9 9 16 16'/>"));
        rejectsBeforeLibrary(svg(RED + "<path d='M0 0h16' stroke='red' stroke-width='1e20'/>"));
        rejectsBeforeLibrary(svg(RED + "<path d='M0 0h16' stroke='red' stroke-dasharray='1e-7'/>"));
        rejectsBeforeLibrary(svg(RED + "<style>path{vector-effect:non-scaling-stroke;stroke:red;stroke-dasharray:1e-7}</style><path d='M0 0h16'/>"));
        assertThat(convert(svg(RED + "<g id='a'><use href='#a'/></g>"))).isEmpty();
        var chain = new StringBuilder(RED + "<g id='u0'>" + RED + "</g>");
        for (int i = 1; i < 12; i++) {
            chain.append("<g id='u").append(i).append("'>").append(("<use href='#u" + (i - 1) + "'/>").repeat(20)).append("</g>");
        }
        assertThat(convert(svg(chain.toString()))).isEmpty();
    }


    static Stream<Arguments> limits() {
        String coordinates = "<path d='M0 0H%sV2500H0z'/>";
        String numbers = "<path d='M0 0C" + "1 9 9 1 9 9 ".repeat(4_999) + "'/>";
        String stroke = "<path d='M0 0h16' stroke='red' stroke-width='%s'/>";
        String document = svg(RED);
        return Stream.of(
            Arguments.of("뿌리까지 센 요소 500개", svg(RED.repeat(499)), svg(RED.repeat(500))),
            Arguments.of("뿌리까지 센 깊이 20", nested(18), nested(19)),
            Arguments.of("use 겹침 2", chained(2), chained(3)),
            Arguments.of("use 로 늘린 도형 500개", reused(20, 25), reused(21, 24)),
            Arguments.of("viewBox 의 한 변 4096", sized("viewBox='0 0 4096 4096'"), sized("viewBox='0 0 4097 4096'")),
            Arguments.of("문서에 적힌 한 변 4096", sized("width='4096' height='4096'"), sized("width='4096' height='4097'")),
            Arguments.of("네 배로 그리는 좌표 10000", svg(coordinates.formatted("2500")), svg(coordinates.formatted("2501"))),
            Arguments.of("path 명령 10000개", svg("<path d='M0 0h9v9H0" + "h1h-1".repeat(4_998) + "'/>"),
                svg("<path d='M0 0h9v9H0" + "h1h-1".repeat(4_998) + "z'/>")),
            Arguments.of("문서 전체의 숫자 30000개", svg(numbers), svg(numbers + "<g opacity='1'/>")),
            Arguments.of("숫자 하나의 길이 32자", svg(RED + "<g opacity='0." + "5".repeat(30) + "'/>"), svg(RED + "<g opacity='0." + "5".repeat(31) + "'/>")),
            Arguments.of("숫자 하나의 크기 1000000", svg(RED + "<defs><rect x='1000000'/></defs>"), svg(RED + "<defs><rect x='1000001'/></defs>")),
            Arguments.of("이름 128자", svg(RED + "<g id='" + "a".repeat(128) + "'/>"), svg(RED + "<g id='" + "a".repeat(129) + "'/>")),
            Arguments.of("네 배로 그리는 획의 굵기 1250", svg(stroke.formatted("1250")), svg(stroke.formatted("1251"))),
            Arguments.of("입력 128 KiB", document + " ".repeat(SiteIconPng.MAX_INPUT_BYTES - document.length()),
                document + " ".repeat(SiteIconPng.MAX_INPUT_BYTES - document.length() + 1)));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("limits")
    @Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("상한에 꼭 맞춘 SVG 는 라이브러리까지 거쳐 그리고, 상한을 조금이라도 넘으면 버린다")
    void keepsLimitsAtTheEdge(String name, String within, String beyond) throws IOException {
        converted(within);

        assertThat(convert(beyond)).isEmpty();
    }


    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("좁은 자리에서 수없이 겹치는 긴 곡선도 도형 하나면 멈추지 않고 그린다")
    void drawsTangledCurve() throws IOException {
        converted(svg(tangled(7_400)));
    }


    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("긴 곡선을 use 로 되풀이하면 다 그리지 않고 시간 상한에서 버린다")
    void stopsRepeatedCurvesAtDeadline() throws Exception {
        String document = svg("<defs>" + tangled(2_000) + "</defs>" + "<use href='#p'/>".repeat(490));
        byte[] body = document.getBytes(StandardCharsets.UTF_8);
        var reads = new AtomicInteger();
        SiteIconSvg.checked(body, new SiteIconSvg.Deadline(reads::getAndIncrement, Long.MAX_VALUE));
        int whileChecking = 1 + reads.get();
        reads.set(0);

        // 그리기 시작한 뒤로는 시계를 읽을 때마다 0.1초가 지난다. 컴퓨터의 빠르기와 상관없이 열 번째에 1초가 된다.
        assertThat(SiteIconPng.convert(body, () -> Duration.ofMillis(100L * Math.max(0, reads.incrementAndGet() - whileChecking)).toNanos())).isEmpty();
        assertThat(reads).hasValue(whileChecking + 10);
    }


    static Stream<Arguments> prefixes() {
        return Stream.of(
            Arguments.of("BOM", "\ufeff", true),
            Arguments.of("BOM 뒤의 줄바꿈", "\ufeff\r\n", true),
            Arguments.of("XML 이 정한 빈칸", " \t\r\n", true),
            Arguments.of("BOM 둘", "\ufeff\ufeff", false),
            Arguments.of("줄바꿈 뒤의 BOM", "\n\ufeff", false),
            Arguments.of("전각 공백", "\u3000", false),
            Arguments.of("BOM 뒤의 전각 공백", "\ufeff\u3000", false),
            Arguments.of("XML 이 받지 않는 빈칸", "\u000b", false));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("prefixes")
    @DisplayName("문서 앞의 BOM 과 공백은 라이브러리가 원문을 읽을 때와 똑같이 받거나 버린다")
    void readsPrefixLikeLibrary(String name, String prefix, boolean accepted) {
        String document = prefix + svg(RED);
        var library = new SVGLoader().load(new ByteArrayInputStream(document.getBytes(StandardCharsets.UTF_8)), null, LoaderContext.createDefault());

        assertThat(library != null).isEqualTo(accepted);
        assertThat(convert(document).isPresent()).isEqualTo(accepted);
    }


    static Stream<String> trailingSpaces() {
        return Stream.of("fill:red\u3000", "fill:red\u3000;stroke:none", "fill:red\u2003", "fill:url(#g)\u3000", "opacity:0\u3000", "display:none\u3000",
            "stroke:red;stroke-width:4\u3000", "stroke-dasharray:none\u3000");
    }


    @ParameterizedTest(name = "{index}")
    @MethodSource("trailingSpaces")
    @DisplayName("style 선언의 값 끝에 전각 공백이 있으면 라이브러리가 다른 값으로 읽으므로 넘기지 않고 버린다")
    void rejectsTrailingWideSpace(String style) {
        rejectsBeforeLibrary(svg(RED + "<rect width='9' height='9' style='" + style + "'/>"));
    }


    static Stream<Arguments> spacedValues() {
        String box = "<rect width='9' height='9' fill='red' ";
        String line = "<path d='M3 3h9v9' fill='none' stroke='red' stroke-width='4' ";
        String gradient = "<linearGradient id='g' x2='8'%s><stop stop-color='red'/><stop stop-color='blue' offset='%s'/></linearGradient>"
            + "<rect width='9' height='9' fill='url(#g)'/>";
        return Stream.of(
            Arguments.of("칠", "<rect width='9' height='9' fill='%s'/>", "red"),
            Arguments.of("십육진수 색", "<rect width='9' height='9' fill='%s'/>", "#ff0000"),
            Arguments.of("그러데이션을 가리키는 칠", gradient.formatted("", "1").replace("url(#g)", "%s"), "url(#g)"),
            Arguments.of("불투명도", box + "opacity='%s'/>", ".5"),
            Arguments.of("보임", box + "display='%s'/>" + "<circle r='3'/>", "none"),
            Arguments.of("너비", "<rect height='9' fill='red' width='%s'/>", "9"),
            Arguments.of("반지름", "<circle cx='8' cy='8' fill='red' r='%s'/>", "5"),
            Arguments.of("획의 굵기", "<path d='M3 3h9' stroke='red' stroke-width='%s'/>", "4"),
            Arguments.of("획의 끝", line + "stroke-linecap='%s'/>", "round"),
            Arguments.of("획의 이음새", line + "stroke-linejoin='%s'/>", "round"),
            Arguments.of("칠하는 규칙", "<path d='M1 1h9v9H1zM2 2h5v5H2z' fill='red' fill-rule='%s'/>", "evenodd"),
            Arguments.of("다시 쓰기", "<defs><rect id='a' width='9' height='9' fill='red'/></defs><circle r='3'/><use href='%s'/>", "#a"),
            Arguments.of("그러데이션의 자리", gradient.formatted("", "%s"), ".5"),
            Arguments.of("그러데이션의 단위", gradient.formatted(" gradientUnits='%s'", "1"), "userSpaceOnUse"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("spacedValues")
    @Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("속성 값의 앞뒤에 전각 공백이 있으면 라이브러리는 다른 그림을 그리므로 넘기지 않고 버린다")
    void rejectsWideSpaceReadDifferently(String name, String element, String value) {
        String plain = svg(element.formatted(value));
        assertThat(convert(plain)).isPresent();

        for (String spaced : List.of("\u3000" + value, value + "\u3000")) {
            String document = svg(element.formatted(spaced));
            assertThat(drawnByLibrary(document)).as(spaced).isNotEqualTo(drawnByLibrary(plain));
            rejectsBeforeLibrary(document);
            assertThat(convert(document)).isEmpty();
        }
    }


    static Stream<Arguments> spacedLists() {
        return Stream.of(
            Arguments.of("d", "M1 1h9v9H1z"), Arguments.of("points", "1 1 9 1 9 9"), Arguments.of("transform", "translate(1 0) scale(1,.5)"),
            Arguments.of("fill", "rgb(1, 200, 3)"), Arguments.of("viewBox", "0 0 16 16"), Arguments.of("preserveAspectRatio", "xMidYMid meet"),
            Arguments.of("enable-background", "new 0 0 16 16"));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("spacedLists")
    @DisplayName("여러 값을 이어 적는 속성은 전각 공백을 어디에 끼우거나 빈칸 대신 써도 라이브러리에 넘기지 않고 버린다")
    void rejectsWideSpaceInLists(String name, String value) throws Exception {
        String document = svg(RED + "<g " + name + "='%s'/>");
        SiteIconSvg.checked(document.formatted(value).getBytes(StandardCharsets.UTF_8), new SiteIconSvg.Deadline(() -> 0, 1));

        for (int at = 0; at <= value.length(); at++) {
            rejectsBeforeLibrary(document.formatted(value.substring(0, at) + "\u3000" + value.substring(at)));
            if (at < value.length() && value.charAt(at) == ' ') {
                rejectsBeforeLibrary(document.formatted(value.substring(0, at) + "\u3000" + value.substring(at + 1)));
            }
        }
    }


    @Test
    @DisplayName("style 선언의 이름 앞뒤와 값 앞에 있는 전각 공백은 라이브러리도 지우므로 없는 것과 똑같이 그린다")
    void drawsWideSpaceAroundDeclarationName() {
        String element = "<rect width='9' height='9' style='%s'/>";
        String plain = svg(element.formatted("fill:red;opacity:.5"));
        String spaced = svg(element.formatted("\u3000fill\u3000:\u3000red;\u3000opacity\u3000:\u3000.5"));

        assertThat(drawnByLibrary(spaced)).isEqualTo(drawnByLibrary(plain));
        assertThat(convert(spaced).orElseThrow()).isEqualTo(convert(plain).orElseThrow());
    }


    @Test
    @DisplayName("전각 공백이나 BOM 을 어디에 끼워도 버리거나 끼우지 않은 것과 똑같이 그린다")
    void neverDrawsSpacesDifferently() {
        String content = "<linearGradient id='g'><stop offset='0' stop-color='blue'/></linearGradient>"
            + "<path d='M1 1h9v9H1z' transform='translate(1 0) scale(1,.5)' fill='red' stroke='none' style='fill:url(#g);stroke:lime;stroke-width:2;opacity:.5;'/>"
            + "<polygon points='9 9 15 9 15 15' class='a b' aria-label='로그인'/><use href='#g' style='display:none'/>";
        byte[] expected = convert(svg(content)).orElseThrow();
        for (String space : List.of("\u3000", "\u2003", "\u00a0", "\ufeff")) {
            int drawn = 0;
            for (int at = 0; at <= content.length(); at++) {
                Optional<byte[]> png = convert(svg(content.substring(0, at) + space + content.substring(at)));
                if (png.isPresent()) {
                    drawn++;
                    assertThat(png.get()).as("%s 앞의 U+%04x", content.substring(at), (int)space.charAt(0)).isEqualTo(expected);
                }
            }
            assertThat(drawn).isPositive();
        }
    }


    @Test
    @DisplayName("문서를 다 확인한 뒤 시간이 지나면 그리지 않고 버린다")
    void stopsAtDeadlineWhileDrawing() throws Exception {
        byte[] body = svg(RED).getBytes(StandardCharsets.UTF_8);
        var reads = new AtomicInteger();
        SiteIconSvg.checked(body, new SiteIconSvg.Deadline(reads::getAndIncrement, Long.MAX_VALUE));
        int whileChecking = 1 + reads.get();
        reads.set(0);

        assertThat(SiteIconPng.convert(body, () -> reads.getAndIncrement() < whileChecking ? 0 : Duration.ofSeconds(1).toNanos())).isEmpty();
        assertThat(reads).hasValue(whileChecking + 1);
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


    /** 라이브러리에 넘기기 전의 확인만 부른다. 시계를 멈춰 두어 시간이 지나서 버려진 것과 섞이지 않는다. */
    private static void rejectsBeforeLibrary(String svg) {
        rejectsBeforeLibrary(svg.getBytes(StandardCharsets.UTF_8));
    }


    private static void rejectsBeforeLibrary(byte[] body) {
        assertThatThrownBy(() -> SiteIconSvg.checked(body, new SiteIconSvg.Deadline(() -> 0, 1)))
            .isInstanceOfAny(IllegalArgumentException.class, XMLStreamException.class, CharacterCodingException.class);
    }


    /** 우리 확인을 거치지 않고 라이브러리가 원문을 읽어 그린 픽셀이다. */
    private static int[] drawnByLibrary(String svg) {
        var document = new SVGLoader().load(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)), null, LoaderContext.createDefault());
        var image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.BLACK);
            document.renderWithPlatform(NullPlatformSupport.INSTANCE, Output.createForGraphics(graphics), new ViewBox(64, 64));
        } finally {
            graphics.dispose();
        }
        return image.getRGB(0, 0, 64, 64, null, 0, 64);
    }


    static String svg(String content) {
        return "<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' viewBox='0 0 16 16'>" + content + "</svg>";
    }


    private static String nested(int groups) {
        return svg("<g>".repeat(groups) + RED + "</g>".repeat(groups));
    }


    /** {@code use} 가 다른 {@code use} 를 거쳐 도형에 닿는 문서다. */
    private static String chained(int depth) {
        var groups = new StringBuilder("<g id='u0'>" + RED + "</g>");
        for (int i = 1; i < depth; i++) {
            groups.append("<g id='u").append(i).append("'><use href='#u").append(i - 1).append("'/></g>");
        }
        return svg("<defs>" + groups + "</defs><use href='#u" + (depth - 1) + "'/>");
    }


    private static String reused(int shapes, int times) {
        return svg("<defs><g id='a'>" + RED.repeat(shapes) + "</g></defs>" + "<use href='#a'/>".repeat(times));
    }


    private static String sized(String size) {
        return "<svg xmlns='http://www.w3.org/2000/svg' " + size + "><rect width='4096' height='4096' fill='red'/></svg>";
    }


    /** 16칸 안에서 스스로 겹치는 곡선이다. 획의 이음새까지 둥글게 그려 재 본 도형 가운데 가장 오래 걸렸다. */
    private static String tangled(int curves) {
        var random = new Random(1);
        var path = new StringBuilder("M0 0");
        for (int i = 0; i < curves; i++) {
            path.append('Q').append(random.nextInt(16)).append(' ').append(random.nextInt(16)).append(' ').append(random.nextInt(16)).append(' ').append(random.nextInt(16));
        }
        return "<path id='p' d='" + path + "' fill='red' stroke='blue' stroke-linejoin='round' stroke-linecap='round'/>";
    }


    /** 느린 컴퓨터에서 시간 상한에 걸려 결과가 달라지지 않게 시계를 멈춰 둔다. */
    private static Optional<byte[]> convert(String svg) {
        return SiteIconPng.convert(svg.getBytes(StandardCharsets.UTF_8), () -> 0);
    }


    private static BufferedImage converted(String svg) throws IOException {
        byte[] png = convert(svg).orElseThrow();
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        return ImageIO.read(new ByteArrayInputStream(png));
    }
}
