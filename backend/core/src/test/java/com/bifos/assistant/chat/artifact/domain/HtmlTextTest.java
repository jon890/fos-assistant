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
}
