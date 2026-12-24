package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoginScreenScriptTest {

    private static String squeeze(String value) {
        return value.replaceAll("\\s+", "");
    }


    @Test
    @DisplayName("요약 식이 요소 번호를 셀 때 쓰는 선택자와 보이는 조건, 주소 없는 링크를 빼는 조건이 읽기 식(page-read.ts)과 같다")
    void refCountingMatchesPageRead() throws Exception {
        String pageRead = Files.readString(Path.of("../browser-image/service/page-read.ts"));
        String loginScreen = Files.readString(Path.of("../browser-image/service/login-screen.ts"));
        Matcher read = Pattern.compile("const\\s+selector\\s*=\\s*(\"[^\"]+\")\\s*;").matcher(pageRead);
        Matcher login = Pattern.compile("const\\s+REF_SELECTOR\\s*=\\s*(\"[^\"]+\")\\s*;").matcher(loginScreen);

        assertThat(read.find()).isTrue();
        assertThat(login.find()).isTrue();
        assertThat(login.group(1)).isEqualTo(read.group(1));
        String visible = squeeze("""
                const box = el.getBoundingClientRect();
                if (box.width <= 0 || box.height <= 0) return false;
                const style = getComputedStyle(el);
                return style.visibility !== "hidden" && style.display !== "none";
            """);
        assertThat(squeeze(pageRead)).contains(visible);
        assertThat(squeeze(loginScreen)).contains(visible);
        Pattern nestedEditor = Pattern.compile(
            "if\\s*\\(\\s*el\\.isContentEditable\\s*&&\\s*el\\.parentElement\\s*&&\\s*el\\.parentElement\\.isContentEditable\\s*\\)\\s*continue;");
        assertThat(nestedEditor.matcher(pageRead).find()).as("읽기 식은 안쪽 편집기 조각을 건너뛴다").isTrue();
        assertThat(nestedEditor.matcher(loginScreen).find()).as("요약 식은 안쪽 편집기 조각을 건너뛴다").isTrue();
        Pattern deadAnchor = Pattern.compile("constdeadAnchor=.*?pointer\"\\)\\);\\};");
        Matcher readAnchor = deadAnchor.matcher(squeeze(pageRead));
        Matcher loginAnchor = deadAnchor.matcher(squeeze(loginScreen));
        assertThat(readAnchor.find()).isTrue();
        assertThat(loginAnchor.find()).isTrue();
        assertThat(loginAnchor.group()).as("누를 수 없는 주소 없는 링크를 빼는 조건").isEqualTo(readAnchor.group());
        assertThat(pageRead).contains("if (deadAnchor(el, selector)) continue;");
        assertThat(loginScreen).contains("if (deadAnchor(el, REF_SELECTOR)) continue;");
    }

}
