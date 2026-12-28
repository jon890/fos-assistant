package com.bifos.assistant.connector.connection.domain;

import java.util.Map;
import java.util.Set;

/** 중계가 원격 호출 전 인자 정책에 대조할 정규화된 문자열과 표시다. */
public record RelayCallArguments(boolean object, Map<String, String> strings, Set<String> present, Set<String> trueBooleans) {

    public RelayCallArguments {
        strings = strings == null ? Map.of() : Map.copyOf(strings);
        present = present == null ? Set.of() : Set.copyOf(present);
        trueBooleans = trueBooleans == null ? Set.of() : Set.copyOf(trueBooleans);
    }
}
