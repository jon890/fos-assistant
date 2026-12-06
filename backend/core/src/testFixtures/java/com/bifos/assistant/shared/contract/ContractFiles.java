package com.bifos.assistant.shared.contract;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 저장소의 Control Plane 계약(`contracts/control-plane/openapi.yaml`)을 읽는 테스트 도구다. 운영 코드는 계약을 읽지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ContractFiles {

    public static final Path CONTRACT_DIR = Path.of("..", "contracts", "control-plane");


    /** 진입 파일을 읽어 `$ref` 로 묶인 영역 파일까지 푼다. 읽기 오류가 있으면 실패한다. */
    public static OpenAPI load() {
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        var result = new OpenAPIV3Parser().readLocation(CONTRACT_DIR.resolve("openapi.yaml").toString(), null, options);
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
