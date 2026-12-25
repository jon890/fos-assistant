package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;

/** 빠진 스킬 기록을 {@code agent_connector_binding.skipped_skills} 에 왕복시킨다. 읽는 법과 읽지 못할 때는 {@link SkippedSkill#fromJson} 이 갖는다. */
@Converter
public class SkippedSkillsConverter extends JsonColumnConverter<SkippedSkills> {

    @Override
    protected String write(SkippedSkills value) {
        return value.json();
    }


    @Override
    protected SkippedSkills read(String column) {
        return new SkippedSkills(SkippedSkill.fromJson(column), column);
    }


    @Override
    protected SkippedSkills absent() {
        return SkippedSkills.NONE;
    }
}
