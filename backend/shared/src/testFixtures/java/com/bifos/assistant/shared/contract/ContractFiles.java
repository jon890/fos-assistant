package com.bifos.assistant.shared.contract;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 저장소의 Control Plane 계약(`contracts/control-plane/openapi.yaml`)을 읽는 테스트 도구다. 운영 코드는 계약을 읽지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ContractFiles {

    public static final Path CONTRACT_DIR = Path.of("..", "contracts", "control-plane");

    /** Gradle 테스트 태스크가 {@link ContractBundle} 로 미리 풀어 둔 계약 파일의 경로를 주는 시스템 속성이다. */
    static final String BUNDLE_PROPERTY = "fos.contract.bundle";


    /**
     * 계약을 `$ref` 까지 풀어 읽는다. 부를 때마다 새 객체를 준다.
     *
     * <p>Gradle 로 돌면 {@link ContractBundle} 이 미리 풀어 둔 JSON 을 읽는다. 풀지 않고 읽으므로 요청 파라미터의 기본값
     * (`style`, `explode`, `required: false`)이 값으로 채워지는 것 말고는 원본을 푼 결과와 같다(2026-12-14 비교).
     * IDE 처럼 그 속성 없이 돌면 원본을 직접 푼다.
     */
    public static OpenAPI load() {
        String bundle = System.getProperty(BUNDLE_PROPERTY);
        if (bundle == null || bundle.isBlank()) {
            return resolve(CONTRACT_DIR.resolve("openapi.yaml"));
        }
        String json;
        try {
            json = Files.readString(Path.of(bundle));
        } catch (IOException e) {
            throw new UncheckedIOException("미리 풀어 둔 계약을 읽지 못했다: " + bundle, e);
        }
        ParseOptions options = new ParseOptions();
        options.setResolve(false);
        return checked(new OpenAPIV3Parser().readContents(json, null, options));
    }


    /** 진입 파일을 읽어 `$ref` 로 묶인 영역 폴더의 도메인 파일까지 푼다. 읽기 오류가 있으면 실패한다. */
    static OpenAPI resolve(Path entry) {
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        return checked(new OpenAPIV3Parser().readLocation(entry.toString(), null, options));
    }


    private static OpenAPI checked(SwaggerParseResult result) {
        if (result.getOpenAPI() == null || (result.getMessages() != null && !result.getMessages().isEmpty())) {
            throw new IllegalStateException("계약을 읽지 못했다: " + result.getMessages());
        }
        return result.getOpenAPI();
    }


    /** 계약의 (메서드, 경로) 연산을 `GET /a/{id}` 같은 키로 모은다. */
    public static Map<String, Operation> operations(OpenAPI api) {
        Map<String, Operation> out = new LinkedHashMap<>();
        for (Map.Entry<String, PathItem> entry : api.getPaths().entrySet()) {
            entry.getValue().readOperationsMap().forEach(
                (method, operation) -> out.put(method.name() + " " + entry.getKey(), operation));
        }
        return out;
    }
}
