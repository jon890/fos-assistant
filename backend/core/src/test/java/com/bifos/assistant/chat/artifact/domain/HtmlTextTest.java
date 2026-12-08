package com.bifos.assistant.chat.artifact.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** HTML 결과물에서 사람이 읽는 글만 꺼내는 규칙을 고정한다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」). */
class HtmlTextTest {

    @Test
    @DisplayName("스크립트, 스타일, 주석은 빼고 태그를 지운 뒤 문단을 줄로 나누고 자주 쓰는 문자 참조를 푼다")
    void extractsReadableText() {
        String html = "<html><head><style>p{color:red}</style><script>alert('x')</script></head><body>"
            + "<!-- 숨김 --><h1>두유 주문</h1><p>합계 &lt;3만 원&gt; &amp; 무료 배송</p><div>내일&nbsp;도착</div></body></html>";

        assertThat(HtmlText.of(html)).isEqualTo("두유 주문\n합계 <3만 원> & 무료 배송\n내일 도착");
    }


    @Test
    @DisplayName("닫히지 않은 스크립트가 있으면 그 뒤를 빼고, 닫히지 않은 여는 태그가 아주 많아도 본문만 남는다")
    void dropsUnclosedHiddenBlocks() {
        assertThat(HtmlText.of("<p>앞 글</p><script>남은 코드 <p>뒤 글</p>")).isEqualTo("앞 글");
        String many = "<p>본문</p>" + "<script x>".repeat(100_000);

        assertThat(HtmlText.of(many)).isEqualTo("본문");
    }


    @Test
    @DisplayName("소문자로 바꾸면 길이가 달라지는 글자(İ)가 앞에 있어도 스크립트를 정확히 빼고 실패하지 않는다")
    void keepsPositionsWithLengthChangingLetters() {
        assertThat(HtmlText.of("İ".repeat(10) + "<script>SECRET()</script><p>본문</p>")).isEqualTo("İ".repeat(10) + " 본문");
        assertThat(HtmlText.of("İ".repeat(40) + "<SCRIPT>SECRET()</SCRIPT>끝")).isEqualTo("İ".repeat(40) + " 끝").doesNotContain("SECRET");
    }


    @Test
    @DisplayName("주석 안의 여는 태그는 블록으로 보지 않고, 이름 앞부분만 같은 태그는 숨길 블록이 아니며, 글자로 쓴 < 는 남긴다")
    void respectsCommentsAndTagNameBoundaries() {
        assertThat(HtmlText.of("<!-- <script --><p>보이는 글</p>")).isEqualTo("보이는 글");
        assertThat(HtmlText.of("<style>a{}</styled-x>숨김</style><p>뒤 글</p>")).isEqualTo("뒤 글");
        assertThat(HtmlText.of("<style-guide>안내 글</style-guide>")).isEqualTo("안내 글");
        assertThat(HtmlText.of("<p>3 < 5 이고 5 > 3</p>")).isEqualTo("3 < 5 이고 5 > 3");
    }


    @Test
    @DisplayName("닫힌 스크립트와 스타일 블록이 아주 많아도 모두 빼고 본문만 남긴다")
    void removesManyClosedBlocks() {
        String many = "<p>본문</p>" + "<script></script><style>a</style>".repeat(20_000) + "<p>끝</p>";

        assertThat(HtmlText.of(many)).isEqualTo("본문\n끝");
    }
}
