package com.bifos.assistant.shared.contract;

import io.swagger.v3.core.util.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Gradle 의 {@code :shared:bundleContract} 가 부른다. 계약의 {@code $ref} 를 한 번 풀어 JSON 한 파일로 쓴다.
 *
 * <p>swagger-parser 는 다른 파일을 가리키는 {@code $ref} 하나를 풀 때마다 그 YAML 파일을 통째로 다시 파싱해, 풀기만 테스트 JVM
 * 마다 CI 에서 약 15초가 걸렸다(2026-12-14 측정). 이 파일을 테스트가 {@link ContractFiles#load()} 로 읽으면 0.1초 안팎이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ContractBundle {

    /** 인자는 계약 진입 파일(openapi.yaml)과 쓸 JSON 파일이다. */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("인자는 <openapi.yaml> <출력 JSON> 이다");
        }
        var api = ContractFiles.resolve(Path.of(args[0]));
        Path out = Path.of(args[1]);
        Files.createDirectories(out.getParent());
        Files.writeString(out, Json.mapper().writeValueAsString(api));
    }
}
