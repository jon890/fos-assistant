package com.bifos.assistant.task.presentation;

import com.bifos.assistant.chat.turn.presentation.ChatDtos.PendingQueueView;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeTarget;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 브리핑 답 [이어 하기] 의 요청과 응답 모양이다. 계약은 {@code docs/features/proactive/resume-yesterday/design.md} 의 「이어 하기 API(PR2)」 가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BriefingResumeDtos {

    /**
     * @param messageId 누른 브리핑 답 메시지 번호
     * @param itemId 결과 블록 항목의 {@code resume} 속성 값
     */
    public record ResumeRequest(@NotNull Long messageId, @NotBlank @Pattern(regexp = "r[0-9]{1,3}") String itemId) {
    }

    /**
     * {@code LIVE} 만 {@code conversationId}, {@code defaultChat}, {@code target} 이 차고 {@code RESUMED} 만 {@code queue} 가 찬다.
     *
     * @param outcome {@code LIVE}, {@code RESUMED}, {@code ALREADY_RUNNING}, {@code STOPPED}, {@code FINISHED}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ResumeView(String outcome, UUID conversationId, Boolean defaultChat, TargetView target, PendingQueueView queue) {

        /** 할 일 보드 대기 카드의 [이어 하기] 도 같은 응답 모양을 쓴다. */
        public static ResumeView of(ResumeAnswer answer, UUID conversationId) {
            ResumeTarget target = answer.target();
            return new ResumeView(answer.outcome().name(), target == null ? null : conversationId, target == null ? null : target.defaultChat(),
                target == null ? null : new TargetView(target.kind(), target.id(), target.messageId(), target.askIndex()),
                answer.queue() == null ? null : PendingQueueView.from(answer.queue()));
        }
    }

    /**
     * 살아 있는 카드다. 종류에 맞는 칸만 찬다.
     *
     * @param kind {@code approval}, {@code handoff}, {@code ask}, {@code question}
     */
    public record TargetView(String kind, String id, Long messageId, Integer askIndex) {
    }
}
