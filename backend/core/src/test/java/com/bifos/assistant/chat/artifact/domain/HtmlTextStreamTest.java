package com.bifos.assistant.chat.artifact.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 글자 흐름으로 HTML 의 보이는 글을 뽑는 {@link HtmlTextStream} 이 글 전체로 뽑는 {@link HtmlTextReference}(흐름으로 바꾸기 전 구현)와 같은 글을 내는지 본다
 * (file-space-read 스펙 DECISION13, 설계의 「글 풀기」). 큰 HTML 도 글 전체를 메모리에 두지 않고 읽으려고 흐름으로 바꿨다.
 */
class HtmlTextStreamTest {
    private static final Charset CP949 = Charset.forName("x-windows-949");
    /** 무작위 HTML 을 만드는 조각이다. 태그, 숨길 블록, 주석, 문자 참조, 공백, 글자로 쓴 {@code <} 가 섞이게 한다. */
    private static final List<String> PIECES = List.of(
        "<p>", "</p>", "<div class=\"a\">", "</div>", "<br>", "<br/>", "<BR />", "</li>", "<h1>", "</H1>", "<span>", "</span>",
        "<script>", "</script>", "<SCRIPT type=\"x\">", "</Script >", "<style>", "</style>", "<scripts>", "</scrip", "<noscript>",
        "</noscript>", "<template>", "</template>", "<!--", "-->", "--->", "<!doctype html>", "<!-x>", "<?xml?>", "&amp;", "&lt;",
        "&gt;", "&quot;", "&apos;", "&nbsp;", "&#39;", "&am", "&&lt;", "&amp;lt;", "3 < 5", "<", ">", " ", "  ", "\t", "\n", "\n\n",
        "\u000B", "\f", "\r", "\r\n", "\u001C", "　", "식비", "12,000원", "a", "Z", new String(Character.toChars(0x1F600)), "-", "--", "/", "</");


    @Test
    @DisplayName("무작위로 섞은 HTML 2,000개에서 흐름으로 뽑은 글이 글 전체로 뽑은 글과 같다")
    void matchesWholeTextExtraction() {
        Random random = new Random(20261209);
        for (int sample = 0; sample < 2000; sample++) {
            StringBuilder html = new StringBuilder();
            int pieces = 1 + random.nextInt(60);
            for (int at = 0; at < pieces; at++) {
                html.append(PIECES.get(random.nextInt(PIECES.size())));
            }
            assertThat(stream(html.toString())).as("원문: %s", html).isEqualTo(HtmlTextReference.of(html.toString()));
        }
    }


    @Test
    @DisplayName("스크립트와 스타일, 주석 안의 글은 빼고 줄을 바꾸는 태그는 줄바꿈이 되며 문자 참조는 풀린다")
    void dropsHiddenBlocksAndUnescapes() {
        String html = "<!doctype html><title>보고</title><script>alert('숨은 글 </p>')</script><style>p{}</style>"
            + "<!-- 주석 --><h1>식비 &amp; 교통</h1><p>  12,000원&nbsp;&nbsp;합계 </p><p>3 &lt; 5</p>";

        assertThat(stream(html)).isEqualTo("보고 식비 & 교통\n12,000원 합계\n3 < 5").isEqualTo(HtmlTextReference.of(html));
    }


    @Test
    @DisplayName("닫히지 않은 태그, 주석, 숨길 블록은 그 뒤를 모두 빼고 끝의 < 하나는 남긴다")
    void dropsUnclosedTail() {
        for (String html : List.of("앞 <p 뒤", "앞 <!-- 뒤", "앞 <script>뒤", "앞 <script>뒤</script", "앞 <", "앞 <!", "앞 <!-")) {
            assertThat(stream(html)).as(html).isEqualTo(HtmlTextReference.of(html));
        }
    }


    @Test
    @DisplayName("태그와 문자 참조, 숨길 블록의 닫는 태그가 풀기 버퍼(8KB) 경계에 걸려도 글 전체로 뽑은 글과 같다")
    void bufferBoundariesDoNotChangeText() {
        for (int shift = 0; shift < 12; shift++) {
            String html = "가".repeat(8189 + shift) + "<p>식비&amp;교통</p><script>x</SCRIPT>끝&nbsp;글";
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            String expected = HtmlTextReference.of(html);

            assertThat(VaultTextDecoding.window(body, 0, Integer.MAX_VALUE, true).orElseThrow().text()).as("shift %d", shift).isEqualTo(expected);
            assertThat(VaultTextDecoding.window(html.getBytes(CP949), 8185, 20, true).orElseThrow())
                .isEqualTo(new VaultTextDecoding.Window(expected.substring(8185, Math.min(expected.length(), 8205)), expected.length()));
        }
    }


    private static String stream(String html) {
        StringBuilder out = new StringBuilder();
        HtmlTextStream visible = new HtmlTextStream(out::append);
        for (int at = 0; at < html.length(); at++) {
            visible.accept(html.charAt(at));
        }
        visible.end();
        return out.toString();
    }
}
