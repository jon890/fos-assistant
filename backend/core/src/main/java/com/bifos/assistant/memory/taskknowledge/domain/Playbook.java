package com.bifos.assistant.memory.taskknowledge.domain;

import java.util.List;
import java.util.Optional;

/**
 * 사이트 원문에서 해석한 메타데이터와 절이다. {@code loginValuesNever} 는 앞머리 {@code login_values: never} 가 있는가이고, 참이면 이 사이트에 넣은 로그인
 * 값을 저장하지 않는다(docs/features/connectors/card-statement/design.md 의 「누가 정하는가」).
 */
public record Playbook(
    String site, String title, List<String> domains, String connector, List<Section> sections, boolean loginValuesNever) {

    /** 로그인 값을 저장하지 않는다는 표시가 없는 작업 지식이다. */
    public Playbook(String site, String title, List<String> domains, String connector, List<Section> sections) {
        this(site, title, domains, connector, sections, false);
    }


    /** 절만 바꾼 작업 지식이다. */
    public Playbook withSections(List<Section> changed) {
        return new Playbook(site, title, domains, connector, changed, loginValuesNever);
    }


    /** 사이트가 아닌 브라우저 공통 요령인가. */
    public boolean common() {
        return PlaybookFormat.common(site);
    }


    /** 그 key 의 overlay 가 붙는 절이다. 접수 방식에 따라 {@code -choice} 절만 있어도 찾는다. */
    public Optional<Section> overlaySection(String key) {
        return sections.stream().filter(section -> TaskOverlay.sectionKey(section.key()).equals(key)).findFirst();
    }


    public record Section(String key, String title, String file, String body) {
    }
}
