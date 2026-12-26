package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/** 글의 길이와 기한의 모양은 도구가 어느 칸이 틀렸는지 알리며 거절하므로 받은 그대로 넘긴다. */
public record FollowUpProposeArguments(
    @ToolField(value = "사용자가 시킨 할 일이면 할 일 그대로, 스스로 낸 제안이면 " + ProposalText.TITLE_GUIDE, minLength = 1, maxLength = FollowUpService.TITLE_MAX, asGiven = true) String title,
    @ToolField(name = "due_at", asGiven = true) @Nullable String dueAt,
    @Nullable Boolean waiting,
    @Nullable Boolean requested,
    @ToolField(value = OWN + ProposalText.REASON_GUIDE, maxLength = ProposalText.REASON_MAX, asGiven = true) @Nullable String reason,
    @ToolField(value = OWN + ProposalText.SOURCE_GUIDE, maxLength = ProposalText.SOURCE_MAX, asGiven = true) @Nullable String source,
    @ToolField(value = OWN + ProposalText.OFFER_GUIDE, maxLength = ProposalText.OFFER_MAX, asGiven = true) @Nullable String offer,
    @ToolField(name = "start_text", value = OWN + ProposalText.START_TEXT_GUIDE, maxLength = ProposalText.START_TEXT_MAX, asGiven = true) @Nullable String startText) {


    private static final String OWN = "스스로 낸 제안에만. ";

    public ProposalText text() {
        return new ProposalText(reason, source, offer, startText);
    }


    /** 제목과 제안 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "FollowUpProposeArguments[dueAt=" + dueAt + ", waiting=" + waiting + ", requested=" + requested + "]";
    }
}
