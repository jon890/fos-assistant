package com.bifos.assistant.connector.connection.domain;

import java.util.List;

/**
 * 바인딩 하나의 빠진 에이전트용 스킬 기록이다. 목록과 함께 저장된 글을 쥔다.
 *
 * <p>글을 쥐는 까닭은 바인딩의 다른 칸을 고칠 때도 이 칸이 함께 저장되기 때문이다. 읽지 못했거나 모르는 칸이 든 글을 목록만으로 다시 쓰면 저장된 내용이
 * 지워진다.
 *
 * @param skills 읽은 목록. 읽지 못하면 비어 있다
 * @param json 저장된 글. 기록이 없으면 null 이다
 */
public record SkippedSkills(List<SkippedSkill> skills, String json) {

    static final SkippedSkills NONE = new SkippedSkills(List.of(), null);


    /** 새로 기록할 목록이다. */
    static SkippedSkills of(List<SkippedSkill> skills) {
        return skills == null || skills.isEmpty() ? NONE : new SkippedSkills(List.copyOf(skills), SkippedSkill.toJson(skills));
    }
}
