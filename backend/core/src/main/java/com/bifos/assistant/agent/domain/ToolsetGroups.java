package com.bifos.assistant.agent.domain;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영 배포와 함께 맞추는 toolset 묶음이다. 원본은 리소스 {@value #RESOURCE} 하나다.
 *
 * <p>배포 묶음의 {@code release.json} 이 같은 파일을 {@code hermes_toolsets} 키로 내보내고(scripts/ci/release/release-bundle.ts),
 * 운영 배포가 운영 정책과 비교한다(docs/adr/ADR-20261201-publish-images.md). 목록을 바꾸려면 이 파일만 고친다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolsetGroups {

    static final String RESOURCE = "agent/toolset-groups.json";

    private static final Map<String, List<String>> GROUPS = load();

    /** 사용자별 실행 공간에서 도는 toolset 이다. */
    public static final Set<String> SANDBOXED = group("sandboxed");
    /** 사람이 없는 실행(살펴보기)에서 늘 막는 toolset 이다. */
    public static final Set<String> UNATTENDED_BLOCKED = group("unattended_blocked");


    private static Set<String> group(String key) {
        List<String> names = GROUPS.get(key);
        if (names == null || ("sandboxed".equals(key) && names.isEmpty())) {
            throw new IllegalStateException(RESOURCE + " 에 " + key + " 목록이 없다");
        }
        Set<String> unique = new LinkedHashSet<>(names);
        if (unique.size() != names.size()) {
            throw new IllegalStateException(RESOURCE + " 의 " + key + " 에 같은 이름이 두 번 있다");
        }
        return Set.copyOf(unique);
    }


    private static Map<String, List<String>> load() {
        try (var in = new ClassPathResource(RESOURCE).getInputStream()) {
            Map<String, List<String>> groups = JsonMapper.builder().build().readValue(in, new TypeReference<>() {
            });
            if (!groups.keySet().equals(Set.of("sandboxed", "unattended_blocked"))) {
                throw new IllegalStateException(RESOURCE + " 의 키가 sandboxed, unattended_blocked 가 아니다: " + groups.keySet());
            }
            return groups;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
