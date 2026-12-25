package com.bifos.assistant.orchestration.work.presentation;

import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationStarted;
import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationTarget;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 스킬 맡기기 경로의 요청과 응답이다(docs/features/chat/assistant-hub/spec.md 의 REQ10). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SkillDelegationDtos {

    /**
     * 고른 스킬을 맡긴다.
     *
     * @param conversationId 이어 쓸 대화의 공개 식별자. 없으면 기본 비서와 새 대화를 만든다
     * @param agentCode 맡을 에이전트
     * @param text {@code /<에이전트 이름> · <스킬> [나머지]}
     * @param button 제안의 「시작하기」 처럼 단추가 대신 넣은 글이면 참
     */
    public record SkillDelegationRequest(
        UUID conversationId,
        @NotBlank @Size(max = 64) String agentCode,
        @NotBlank @Size(max = 8000) String text,
        Boolean button) {
    }

    /** 맡긴 대화와 실행이다. 실행은 줄을 서 아직 시작하지 않았으면 null 이다. 결과는 일의 결과 답이 따로 전한다. */
    public record SkillDelegationResponse(UUID conversationId, Long executionId) {

        public static SkillDelegationResponse from(SkillDelegationStarted started) {
            return new SkillDelegationResponse(started.conversation().publicId(), started.executionId());
        }
    }

    /**
     * {@code /} 목록에 보일 에이전트 하나와 그 스킬이다.
     *
     * <p>{@code skills} 는 이름 글 그대로 두고 설명은 {@code skillDescriptions}(이름마다의 설명)로 따로 준다. 배포하는 동안 열려 있던
     * 옛 화면이 새 응답을 받아도, 새 화면이 옛 응답을 받아도 맡기기가 깨지지 않게 하려는 것이다.
     */
    public record SkillDelegationTargetResponse(
        String agentCode, String agentName, List<String> skills, Map<String, String> skillDescriptions) {

        public static SkillDelegationTargetResponse from(SkillDelegationTarget target) {
            Map<String, String> descriptions = new LinkedHashMap<>();
            target.skills().forEach(skill -> descriptions.put(skill.name(), skill.description()));
            return new SkillDelegationTargetResponse(target.agentCode(), target.agentName(),
                target.skills().stream().map(SkillDelegationTarget.Skill::name).toList(), descriptions);
        }
    }
}
