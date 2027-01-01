package com.bifos.assistant.admin.build.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

/** 실행 환경 대신 빌드에 들어간 소스 커밋만 기동 때 읽는다. 읽지 못한 값과 틀린 원문은 내지 않는다. */
@Service
public class BuildRevisionService {
    private static final String RESOURCE = "META-INF/fos-source-commit.txt";
    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}\\n?");
    private static final int COMMIT_LENGTH = 40;

    private final @Nullable String sourceCommit;


    public BuildRevisionService() {
        this(new ClassPathResource(RESOURCE, BuildRevisionService.class.getClassLoader()));
    }


    BuildRevisionService(Resource resource) {
        sourceCommit = read(resource);
    }


    public @Nullable String sourceCommit() {
        return sourceCommit;
    }


    private static @Nullable String read(Resource resource) {
        // 커밋 40자리와 마지막 줄바꿈 한 글자까지만 받는다. 원문은 길어도 모두 읽거나 기록하지 않는다.
        try (var stream = resource.getInputStream()) {
            String value = new String(stream.readNBytes(COMMIT_LENGTH + 2), StandardCharsets.US_ASCII);
            return COMMIT.matcher(value).matches() ? value.substring(0, COMMIT_LENGTH) : null;
        } catch (IOException unreadable) {
            return null;
        }
    }
}
