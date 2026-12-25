package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

/**
 * 작업 하나의 상세다. 요약의 칸이 같은 층에 나온다.
 *
 * @param result 끝난 일의 결과 한 줄
 * @param dueAt 서비스 시간대의 기한. 모델이 그대로 옮길 수 있어 UTC 로 주지 않는다
 * @param steps 끝난 일에 단계가 없으면 null
 * @param links 이어서 읽을 수 있는 결과 답과 결과물. 끝나지 않은 일은 비어 있다
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkTreeDetail(
    @JsonUnwrapped WorkTreeEntry entry, @Nullable String agent, @Nullable String result, @Nullable String error, @Nullable String target,
    @JsonProperty("due_at") @JsonSerialize(using = ToStringSerializer.class) @Nullable OffsetDateTime dueAt, @Nullable List<? extends Step> steps, @Nullable List<Member> members, List<Link> links)
    implements
        WorkTreeReply {

    public sealed interface Step {
    }

    /**
     * 끝나지 않은 일의 단계다.
     *
     * @param retry 거절된 단계를 다시 할 수 있는가. 거절되지 않았으면 null
     * @param asked 맡은 에이전트가 올린 질문이 있으면 참, 없으면 null. 질문의 글은 주지 않는다
     * @param answered 그 질문에 답했는가. 질문이 없으면 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OpenStep(WorkTreeStepKindView kind, @Nullable String title, @Nullable String report, @Nullable String state, @Nullable String need,
        @Nullable String agent, @Nullable String refusal, @Nullable Boolean retry, @Nullable Boolean asked, @Nullable Boolean answered) implements Step {
    }

    /** 끝난 일의 단계다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FinishedStep(FinishedKindView kind, @Nullable String title, @Nullable String target, FinishedStateView state) implements Step {
    }

    /** 함께 끝난 승인 하나다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Member(@Nullable String label, FinishedStateView state) {
    }

    /**
     * @param link {@code work_tree_read} 의 {@code link} 에 그대로 넣는 값
     * @param type 결과물의 종류. 결과 답이면 null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Link(String link, @Nullable String title, @Nullable MessageFileType type) {
    }
}
