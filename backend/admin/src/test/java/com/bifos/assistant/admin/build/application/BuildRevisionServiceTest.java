package com.bifos.assistant.admin.build.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

class BuildRevisionServiceTest {
    private static final String FIRST = "a1".repeat(20);
    private static final String SECOND = "b2".repeat(20);


    @Test
    @DisplayName("빌드의 두 커밋을 서로 구분하고 끝의 줄바꿈 하나만 허용한다")
    void readsExactCommit() {
        assertThat(revision(FIRST)).isEqualTo(FIRST);
        assertThat(revision(SECOND + "\n")).isEqualTo(SECOND);
    }


    @Test
    @DisplayName("없거나 빈 값, 틀린 길이와 모양, 덧붙인 글은 모르는 커밋이다")
    void missingOrMalformedIsUnknown() {
        assertThat(new BuildRevisionService(new ClassPathResource("META-INF/missing-source-commit-test.txt")).sourceCommit()).isNull();
        for (String text : List.of("", "\n", " ", FIRST + "\n\n", FIRST + "\r\n", FIRST + " ", " " + FIRST, FIRST.toUpperCase(Locale.ROOT),
            FIRST.substring(1), FIRST + "a", "g" + FIRST.substring(1), "가" + FIRST.substring(1), FIRST + "\nextra", "a".repeat(2048))) {
            assertThat(revision(text)).isNull();
        }
    }


    @Test
    @DisplayName("서버가 뜰 때 읽은 값은 이후 입력이 바뀌어도 그대로다")
    void readsResourceOnlyOnce() {
        byte[] bytes = FIRST.getBytes(StandardCharsets.US_ASCII);
        BuildRevisionService revision = new BuildRevisionService(new ByteArrayResource(bytes));
        Arrays.fill(bytes, (byte)'b');

        assertThat(revision.sourceCommit()).isEqualTo(FIRST);
    }


    private static @Nullable String revision(String text) {
        return new BuildRevisionService(new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8))).sourceCommit();
    }
}
