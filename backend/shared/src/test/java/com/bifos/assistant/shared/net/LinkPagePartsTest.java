package com.bifos.assistant.shared.net;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.net.LinkPageParts.PreviewImage;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LinkPagePartsTest {

    @Test
    @DisplayName("값 없는 긴 속성의 길이가 두 배면 검사하는 문자 수도 거의 두 배만 증가한다")
    void scansValuelessNamesOnce() {
        int shorter = scannedCharacters(2_000);
        int longer = scannedCharacters(4_000);

        assertThat(longer).isBetween(shorter, 2 * shorter + 20);
    }


    @Test
    @DisplayName("BOM 뒤의 사이트 이름과 아이콘을 읽고 다른 속성의 따옴표 안에 숨은 선언은 건너뛴다")
    void readsOnlyHeadDeclarations() {
        var head = LinkPageParts.siteHead("\ufeff<head><meta data-value=\"property='og:site_name' content='가짜'\">"
            + "<meta property='og:site_name' content='공개 이름'><link title='href=/wrong.png' rel='shortcut icon' href='/real.png'>"
            + "</head><body><link rel='icon' href='/body.png'>");

        assertThat(head.name()).isEqualTo("공개 이름");
        assertThat(head.icons()).containsExactly("/real.png");
    }


    @Test
    @DisplayName("사진 후보는 페이지에 적힌 순서와 상관없이 og:image, secure_url, twitter:image, 상품 정보의 차례이고 이름마다 첫 값 하나다")
    void ordersPreviewCandidates() {
        String html = jsonLd("{\"@type\":\"Product\",\"image\":\"https://img.example.com/ld.png\"}")
            + jsonLd("{\"@type\":\"Product\",\"image\":\"https://img.example.com/other-product.png\"}")
            + "<meta name='twitter:image' content='https://img.example.com/tw.png?a=1&amp;b=2'>"
            + "<meta property='og:image:secure_url' content='https://img.example.com/secure.png'>"
            + "<meta property='og:image' content=' '>"
            + "<meta property='og:image' content='https://img.example.com/og.png'>"
            + "<meta property='og:image' content='https://img.example.com/og2.png'>";

        assertThat(addresses(html)).containsExactly(
            "https://img.example.com/og.png",
            "https://img.example.com/secure.png",
            "https://img.example.com/tw.png?a=1&b=2",
            "https://img.example.com/ld.png");
    }


    @Test
    @DisplayName("같은 주소를 여러 자리에 적은 페이지의 후보는 하나다")
    void keepsSameCandidateOnce() {
        String html = "<meta property='og:image' content='/a.png'><meta name='twitter:image' content='/a.png'>"
            + jsonLd("{\"@type\":\"Product\",\"image\":\"/a.png\"}");

        assertThat(addresses(html)).containsExactly("/a.png");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"@type\":\"Product\",\"image\":\"/p.png\"}",
        "{\"@type\":\"Product\",\"image\":[\"/p.png\",\"/q.png\"]}",
        "{\"@type\":\"Product\",\"image\":{\"@type\":\"ImageObject\",\"url\":\"/p.png\"}}",
        "{\"@type\":\"Product\",\"image\":[{\"url\":\"/p.png\"}]}",
        "{\"@type\":\"Product\",\"image\":{\"@type\":\"ImageObject\",\"contentUrl\":\"/p.png\",\"url\":\"/page\"}}",
        "[{\"@type\":\"Product\",\"image\":{\"contentUrl\":\"/p.png\"}},{\"@type\":\"Product\",\"image\":\"/related.png\"}]",
        "{\"@type\":\"https://schema.org/Product\",\"image\":\"/p.png\"}",
        "{\"@type\":\"http://schema.org/Product\",\"image\":\"/p.png\"}",
        "{\"@type\":[\"Thing\",\"Product\"],\"image\":\"/p.png\"}",
        "[{\"@type\":\"BreadcrumbList\",\"image\":\"/x.png\"},{\"@type\":\"Product\",\"image\":\"/p.png\"}]",
        "{\"@graph\":[{\"@type\":\"Organization\",\"image\":\"/x.png\"},{\"@type\":\"Product\",\"image\":\"/p.png\"}]}"
    })
    @DisplayName("상품 사진은 글, 배열의 첫 항목, 객체의 contentUrl 이나 url 에서 읽고 상품은 맨 위, 배열, @graph 에서 찾는다")
    void readsProductImageShapes(String json) {
        assertThat(addresses(jsonLd(json))).containsExactly("/p.png");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "", "null", "3", "{\"@type\":\"Product\"", "{\"@type\":\"Product\"}", "{\"@type\":\"Product\",\"image\":[]}",
        "{\"@type\":\"Product\",\"image\":{\"url\":3}}", "{\"@type\":\"Article\",\"image\":\"/x.png\"}"
    })
    @DisplayName("깨졌거나 상품 사진이 없는 JSON-LD 는 그것만 건너뛰고 다음 상품 정보를 읽는다")
    void skipsUnusableJsonLd(String json) {
        assertThat(addresses(jsonLd(json))).isEmpty();
        assertThat(addresses(jsonLd(json) + jsonLd("{\"@type\":\"Product\",\"image\":\"/p.png\"}")))
            .containsExactly("/p.png");
    }


    @Test
    @DisplayName("JSON-LD 가 아닌 스크립트 속의 글은 상품 정보로 읽지 않고, 상한보다 긴 script 태그 뒤의 상품 정보는 읽는다")
    void readsOnlyJsonLdScripts() {
        String product = "{\"@type\":\"Product\",\"image\":\"/p.png\"}";
        assertThat(addresses("<script>var a = '<script type=\"application/ld+json\">" + product + "';</script>")).isEmpty();

        String longTag = "<script src=\"data:text/javascript;base64," + "A".repeat(LinkPageParts.MAX_TAG_CHARS) + "\"></script>";
        assertThat(addresses(longTag + "<SCRIPT data-x TYPE='application/LD+JSON; charset=utf-8'>" + product + "</SCRIPT >"))
            .containsExactly("/p.png");
    }


    @Test
    @DisplayName("후보마다 나온 자리를 붙인다. secure_url 도 대표 사진이고, 같은 주소는 앞의 자리다")
    void namesCandidateSources() {
        String product = jsonLd("{\"@type\":\"Product\",\"image\":\"/ld.png\"}");
        String html = "<meta property='og:image' content='/a.png'><meta property='og:image:secure_url' content='/b.png'>"
            + "<meta name='twitter:image' content='/c.png'>" + product;
        assertThat(LinkPageParts.previewImages(html)).extracting(PreviewImage::source)
            .containsExactly(PreviewSource.OG, PreviewSource.OG, PreviewSource.TWITTER, PreviewSource.JSON_LD);

        assertThat(LinkPageParts.previewImages("<meta property='og:image' content='/ld.png'>" + product))
            .containsExactly(new PreviewImage(PreviewSource.OG, "/ld.png"));
    }


    @ParameterizedTest
    @ValueSource(ints = {400, 5_000, 200_000})
    @DisplayName("깊게 겹친 JSON-LD 뒤에 정상 상품 정보가 있으면 큰 입력에서도 예외 없이 그 사진을 찾는다")
    void findsProductAfterDeeplyNestedJson(int depth) {
        String product = jsonLd("{\"@type\":\"Product\",\"image\":\"/p.png\"}");
        String arrays = "[".repeat(depth) + "]".repeat(depth);
        String objects = "{\"a\":".repeat(depth) + "1" + "}".repeat(depth);
        String graphs = "{\"@graph\":[".repeat(depth) + "]}".repeat(depth);
        String unclosed = "[".repeat(depth);

        for (String nested : List.of(arrays, objects, graphs, unclosed)) {
            assertThat(addresses(jsonLd(nested) + product)).containsExactly("/p.png");
        }
    }


    @Test
    @DisplayName("상품 사진의 주소는 길이 상한까지만 받고, 넘으면 객체의 다른 칸이나 다음 상품을 본다")
    void skipsTooLongProductImage() {
        String longest = "/" + "p".repeat(LinkPageParts.MAX_IMAGE_URL_CHARS - 1);
        String tooLong = longest + "p";
        String next = jsonLd("{\"@type\":\"Product\",\"image\":\"/next.png\"}");

        assertThat(addresses(jsonLd("{\"@type\":\"Product\",\"image\":\"" + longest + "\"}"))).containsExactly(longest);
        assertThat(addresses(jsonLd("{\"@type\":\"Product\",\"image\":\"" + tooLong + "\"}"))).isEmpty();
        assertThat(addresses(jsonLd("{\"@type\":\"Product\",\"image\":\"" + tooLong + "\"}") + next)).containsExactly("/next.png");
        assertThat(addresses(jsonLd("{\"@type\":\"Product\",\"image\":{\"contentUrl\":\"" + tooLong + "\",\"url\":\"/p.png\"}}")))
            .containsExactly("/p.png");
    }


    private static List<String> addresses(String html) {
        return LinkPageParts.previewImages(html).stream().map(PreviewImage::address).toList();
    }


    private static String jsonLd(String json) {
        return "<script type=\"application/ld+json\">" + json + "</script>";
    }


    private static int scannedCharacters(int length) {
        var text = new CountingText(" " + "x".repeat(length) + " content='이름'");
        assertThat(LinkPageParts.attributes(text, 0, Set.of("content"))).containsEntry("content", "이름");
        return text.reads;
    }


    private static final class CountingText implements CharSequence {
        private final String text;
        private int reads;


        private CountingText(String text) {
            this.text = text;
        }


        @Override
        public int length() {
            return text.length();
        }


        @Override
        public char charAt(int index) {
            reads++;
            return text.charAt(index);
        }


        @Override
        public CharSequence subSequence(int start, int end) {
            return text.subSequence(start, end);
        }
    }
}
