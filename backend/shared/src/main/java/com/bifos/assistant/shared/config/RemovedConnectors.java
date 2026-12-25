package com.bifos.assistant.shared.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;

/** 카탈로그와 기존 연결에 남아 있어도 실행하지 않는 플러그인이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RemovedConnectors {
    private static final Set<String> IDS = load();


    public static boolean contains(String connectorId) {
        return connectorId != null && IDS.contains(connectorId);
    }


    /** 없앤 플러그인의 번호 전부다. 비어 있지 않다. */
    public static Set<String> ids() {
        return IDS;
    }


    private static Set<String> load() {
        try {
            var ids = new ClassPathResource("connector/removed.txt").getContentAsString(StandardCharsets.UTF_8)
                .lines().map(String::strip).filter(line -> !line.isEmpty()).collect(Collectors.toUnmodifiableSet());
            if (ids.isEmpty()) {
                throw new IllegalStateException("재실행을 막을 플러그인 이름이 없습니다.");
            }
            return ids;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
