package com.bifos.assistant.memory.taskknowledge.domain;

import java.util.List;

/** 사이트 원문에서 해석한 메타데이터와 절이다. */
public record Playbook(String site, String title, List<String> domains, String connector, List<Section> sections) {

    public record Section(String key, String title, String file, String body) {
    }
}
