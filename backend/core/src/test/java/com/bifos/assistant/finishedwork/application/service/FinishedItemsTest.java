package com.bifos.assistant.finishedwork.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 원고 저장 승인은 묶이지 않고, 결과 모름이면 원고 저장 카드의 안내 종류를 준다(todo-screen 스펙 DECISION11, 설계 「펼친 내용(PR1)」). */
class FinishedItemsTest {
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");
    private static final Long ROOM = 1L;
    private static final Long ANSWER = 10L;


    @Test
    @DisplayName("같은 답의 같은 도구라도 원고 저장 승인은 한 줄씩이고, 결과 모름 원고 저장은 CONTENT_DRAFT 안내를 갖는다")
    void contentDraftApprovals() {
        FinishedApproval saved = draft(ActionStatus.SUCCEEDED, FROM.plusSeconds(10));
        FinishedApproval unknown = draft(ActionStatus.UNKNOWN, FROM.plusSeconds(20));
        FinishedItems items = new FinishedItems(ZoneId.of("Asia/Seoul"), FROM, FROM.plusSeconds(7 * 86400), Map.of(ANSWER, ANSWER), Set.of(ANSWER),
            Map.of(ROOM, new ConversationFact(ROOM, UUID.randomUUID(), ConversationPurpose.ROOM, false)), Map.of(), Map.of(), Map.of(), Map.of());

        List<FinishedItem> found = items.build(List.of(), List.of(), List.of(saved, unknown), List.of());

        assertThat(found).extracting(FinishedItem::key)
            .containsExactly("approval:" + unknown.publicId(), "approval:" + saved.publicId());
        assertThat(found.getFirst().state()).isEqualTo(FinishedStateView.UNKNOWN);
        assertThat(found.getFirst().detail().acknowledgeNotice()).isEqualTo("CONTENT_DRAFT");
        assertThat(found.getLast().detail().acknowledgeNotice()).isNull();
    }


    private static FinishedApproval draft(ActionStatus status, Instant executedAt) {
        return new FinishedApproval(executedAt.toEpochMilli(), UUID.randomUUID(), ANSWER, ROOM, "naver-blog", "네이버 블로그", "save_draft",
            "원고 저장", ToolRisk.WRITE, status, null, executedAt, true, null);
    }
}
