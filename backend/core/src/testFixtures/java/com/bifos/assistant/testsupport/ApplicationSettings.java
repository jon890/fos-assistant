package com.bifos.assistant.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * 스프링 컨텍스트 없이 {@code application.yml} 의 값으로 설정 타입을 만든다.
 *
 * <p>설정의 기본값은 {@code application.yml} 한 곳에만 둔다([rule-24]). 기본값이 필요한 검사는 값을 다시 적지 않고 여기서 받고, 다른 값이 필요한
 * 칸만 {@code 이름=값} 으로 덮는다. 실행 환경의 환경 변수와 시스템 속성은 읽지 않는다. 값 검사({@code @Validated})는 하지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ApplicationSettings {

    /** 기본값이 없어 환경이 꼭 주는 값이다. 실재하지 않는 시험 값이다. */
    private static final Map<String, Object> REQUIRED = Map.ofEntries(
        Map.entry("ASSISTANT_JWT_SECRET", "test-secret-test-secret-test-secret-test-secret"),
        Map.entry("ASSISTANT_ATTACHMENT_ROOT", "/example/attachments"),
        Map.entry("ASSISTANT_ATTACHMENT_AGENT_ROOT", "/agent-side/attachments"),
        Map.entry("ASSISTANT_ARTIFACT_ROOT", "/example/artifacts"),
        Map.entry("ASSISTANT_ARTIFACT_AGENT_ROOT", "/agent-side/artifacts"),
        Map.entry("ASSISTANT_SKILL_ROOT", "/example/skills"),
        Map.entry("ASSISTANT_SKILL_AGENT_ROOT", "/agent-side/skills"),
        Map.entry("HERMES_PROFILE_KEY_DIR", "/example/profile-keys"),
        Map.entry("HERMES_DASHBOARD_BASE_URL", "https://hermes-dashboard.example.com"),
        Map.entry("HERMES_DASHBOARD_TOKEN", "test-dashboard-token"),
        Map.entry("HERMES_SHARED_LISTENER_BASE_URL", "https://hermes-listener.example.com"));


    /** {@code application.yml} 의 값에 {@code overrides}({@code 이름=값})를 덮어 만든다. 이름은 prefix 까지 모두 적는다. */
    public static <T> T of(Class<T> type, String... overrides) {
        String prefix = AnnotatedElementUtils.findMergedAnnotation(type, ConfigurationProperties.class).prefix();
        return binder(overrides).bindOrCreate(prefix, type);
    }


    /** {@code application.yml} 과 덮을 값, 시험용 필수 값만 읽는 binder 다. */
    public static Binder binder(String... overrides) {
        var environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        List.copyOf(sources.stream().toList()).forEach(source -> sources.remove(source.getName()));
        Map<String, Object> given = Arrays.stream(overrides).map(pair -> pair.split("=", 2))
            .collect(Collectors.toMap(pair -> pair[0], pair -> pair[1]));
        sources.addLast(new MapPropertySource("overrides", given));
        sources.addLast(new MapPropertySource("required", REQUIRED));
        try {
            new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        environment.setConversionService(new ApplicationConversionService());
        return Binder.get(environment);
    }
}
