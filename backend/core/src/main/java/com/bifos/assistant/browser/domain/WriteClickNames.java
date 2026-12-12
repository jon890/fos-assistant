package com.bifos.assistant.browser.domain;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;

/**
 * 넓힌 누르기에서 쓰기로 보는 단추 이름이다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 트리의 브라우저 경계(PR3)」 「넓힌 누르기」).
 *
 * <p>읽기만 하는 범위에서 정할 수 없는 단추와 링크를 받되, 이름이 목록의 낱말을 담으면 받지 않는다. 목록은 읽기 식 옆의 리소스 파일 하나이고 사이트 목록이 아닌
 * 일반 안전 목록이다. 목록에 없는 쓰기 단추를 누를 수 있는 것은 감당할 몫이고, 글 넣기와 양식 제출 단추는 이 목록과 관계없이 막힌다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WriteClickNames {

    private static final List<String> WORDS = load();


    /** 그 이름이 쓰기 낱말을 담는가. 빈 이름은 담지 않는다. */
    public static boolean write(String label) {
        if (label == null || label.isBlank()) {
            return false;
        }
        String lower = label.toLowerCase(Locale.ROOT);
        return WORDS.stream().anyMatch(lower::contains);
    }


    private static List<String> load() {
        try {
            return new ClassPathResource("browser/write-click-names.txt").getContentAsString(StandardCharsets.UTF_8).lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(line -> line.toLowerCase(Locale.ROOT))
                .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
