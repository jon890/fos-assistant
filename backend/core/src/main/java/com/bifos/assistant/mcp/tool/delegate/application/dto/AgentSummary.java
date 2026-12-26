package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 맡길 수 있는 에이전트 하나다. 매 위임 판단에 실리므로 빈 칸을 뺀다(docs/features/agent/agent-team/spec.md 의 REQ2). profile, 주소, 모델, 공개 범위는 싣지 않는다.
 *
 * @param detachedConnectors 사용자가 직접 떼어 지금 쓸 수 없는 서비스
 * @param preparingConnectors 준비가 끝나지 않아 아직 쓸 수 없는 서비스
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record AgentSummary(
    @JsonInclude(JsonInclude.Include.ALWAYS) String code, @JsonInclude(JsonInclude.Include.ALWAYS) String name, @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description,
    List<String> connectors, List<String> skills, @JsonProperty("detached_connectors") List<String> detachedConnectors,
    @JsonProperty("preparing_connectors") List<Preparing> preparingConnectors) {

    /** @param readyInMinutes 남은 예상 시간. 모르면 null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Preparing(String name, @JsonProperty("ready_in_minutes") @Nullable Integer readyInMinutes) {
    }
}
