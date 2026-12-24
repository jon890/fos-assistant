package com.bifos.assistant.shared.net;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
