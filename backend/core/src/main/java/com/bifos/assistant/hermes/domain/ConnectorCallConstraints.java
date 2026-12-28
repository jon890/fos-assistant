package com.bifos.assistant.hermes.domain;

import java.util.List;
import java.util.Map;

/** 원격 도구 호출에서 중계가 자격 값을 꺼내기 전에 확인할 제한이다. */
public record ConnectorCallConstraints(boolean valid, Map<String, List<String>> allowedValues,
    Map<String, List<String>> optionalValues, List<ConditionalValue> requiredValuesByMethod, List<String> argumentNames, ProfileFile profileFile) {

    public ConnectorCallConstraints {
        allowedValues = allowedValues == null ? Map.of() : Map.copyOf(allowedValues);
        optionalValues = optionalValues == null ? Map.of() : Map.copyOf(optionalValues);
        requiredValuesByMethod = requiredValuesByMethod == null ? List.of() : List.copyOf(requiredValuesByMethod);
        argumentNames = argumentNames == null ? List.of() : List.copyOf(argumentNames);
    }


    /** 프로필 파일 쓰기에 필요한 확인 계정과 경로 제한이다. */
    public record ProfileFile(String identityTool, String identityResultPath, String ownerArgument, String repoArgument,
        String pathArgument, List<String> paths) {

        public ProfileFile {
            paths = paths == null ? List.of() : List.copyOf(paths);
        }
    }

    /** 특정 메서드에서 필수로 허용할 인자 값이다. */
    public record ConditionalValue(String method, String argument, List<String> values) {
        public ConditionalValue {
            values = values == null ? List.of() : List.copyOf(values);
        }
    }
}
