package com.bifos.assistant.architecture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * application 직하에 남아도 되는 타입의 이름 목록이다. 새 이름을 더하지 않고 줄이기만 한다(rule-70).
 *
 * <p>한 줄에 단순 이름 하나를 적고 {@code #} 로 시작하는 줄은 설명이다. 단순 이름이 유일한 것은 {@code SIMPLE_CLASS_NAMES_ARE_UNIQUE} 가 지킨다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ApplicationRootTypes {

    /** 테스트의 작업 폴더인 backend 를 기준으로 한다. */
    private static final Path FILE = Path.of("app/config/archunit/application-root.txt");


    static Set<String> remaining() {
        try {
            return parse(Files.readAllLines(FILE));
        } catch (IOException e) {
            throw new UncheckedIOException("application 직하의 기준 파일을 읽지 못했다: " + FILE.toAbsolutePath(), e);
        }
    }


    static Set<String> parse(List<String> lines) {
        return lines.stream()
            .map(String::strip)
            .filter(line -> !line.isEmpty() && !line.startsWith("#"))
            .collect(Collectors.toUnmodifiableSet());
    }
}
