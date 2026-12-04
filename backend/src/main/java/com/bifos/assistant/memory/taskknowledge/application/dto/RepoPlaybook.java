package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.util.List;

/** 저장소에서 검증을 마친 사이트 설명과 절들이다. */
public record RepoPlaybook(String site, String title, List<String> domains, String connector, String version, List<Section> sections) {

    public String ref(String section) {
        return "repo:" + site + "#" + section;
    }


    public record Section(String key, String title, String file, String body) {
    }
}
