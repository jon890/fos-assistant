package com.bifos.assistant.hermes.domain;

import java.util.List;
import java.util.Map;

/** 원격 도구 호출에서 중계가 자격 값을 꺼내기 전에 확인할 제한이다. */
public record ConnectorCallConstraints(boolean valid, Map<String, List<String>> allowedValues, ProfileFile profileFile) {

    public ConnectorCallConstraints {
        allowedValues = allowedValues == null ? Map.of() : Map.copyOf(allowedValues);
    }


    /** 프로필 파일 쓰기에 필요한 확인 계정과 경로 제한이다. */
    public record ProfileFile(String identityTool, String identityResultPath, String ownerArgument, String repoArgument,
        String pathArgument, List<String> paths) {

        public ProfileFile {
            paths = paths == null ? List.of() : List.copyOf(paths);
        }
    }
}
