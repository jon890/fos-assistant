package com.bifos.assistant.shared.contract;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 테스트 JVM 에서 계약을 한 번 읽고 읽기 전용 검사들이 나눠 쓴다.
 * 맵의 Swagger 값도 읽기 전용으로 다룬다. 값을 바꾸는 테스트는 {@link ContractFiles#load()} 로 따로 읽는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReadOnlyContract {

    private static final Map<String, Schema<?>> SCHEMAS;
    private static final Map<String, Operation> OPERATIONS;

    static {
        var api = ContractFiles.load();
        Map<String, Schema<?>> schemas = new LinkedHashMap<>();
        api.getComponents().getSchemas().forEach(schemas::put);
        SCHEMAS = Collections.unmodifiableMap(schemas);
        OPERATIONS = ContractFiles.operations(api);
    }


    public static Map<String, Schema<?>> schemas() {
        return SCHEMAS;
    }


    public static Operation operation(String key) {
        return OPERATIONS.get(key);
    }
}
