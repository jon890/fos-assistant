package com.bifos.assistant.connector.connection.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * 바인딩 설치가 그 에이전트에 설치하지 못한 에이전트용 스킬 하나다(ADR-20261120 / plugin-agent-skills).
 *
 * <p>목록을 {@code agent_connector_binding.skipped_skills} 에 JSON 글로 둔다. 칸의 뜻은 {@code backend/docs/data-schema.md} 의
 * 「agent_connector_binding」 이 갖는다.
 *
 * @param name 스킬 이름
 * @param reasons 대시보드가 정한 까닭 낱말. 대시보드가 낱말을 더할 수 있어 enum 으로 묶지 않는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SkippedSkill(String name, List<String> reasons) {

    public SkippedSkill {
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }
}
