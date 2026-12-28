package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.purge.application.service.ConversationPurger;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 실제 암호화한 금융 snapshot과 loopback 실행 결과로 purge 뒤 하루 상한 합계도 확인한다. */
class FinancialConversationPurgeTest extends FinancialConnectorTestBase {
    @Autowired
    ChatService chat;
    @Autowired
    ConversationPurger purger;
    @Autowired
    ConnectorActionService publicApproval;


    @Test
    @DisplayName("성공한 금융 주문의 본문은 대화 삭제 때 지우고 실행 기록은 남긴다")
    void erasesSucceededFinancialBodyOnConversationPurge() {
        var pending = request();
        assertThat(publicApproval.approve(user, pending.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        var action = action(pending);
        var stored = contents.findById(action.id()).orElseThrow();
        assertThat(stored.contentKeyId()).isNotNull();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", action.originExecutionId());
        chat.delete(user, action.conversationId());

        assertThat(purger.purgeDue(now)).isPositive();
        var erased = contents.findById(action.id()).orElseThrow();
        assertThat(erased.executionArgsJson()).isNull();
        assertThat(erased.summaryJson()).isNull();
        assertThat(erased.scopeJson()).isNull();
        assertThat(erased.contentKeyId()).isNull();
        assertThat(erased.requestKey()).isEqualTo(stored.requestKey());
        assertThat(erased.executionArgsSha256()).isEqualTo(stored.executionArgsSha256());
        assertThat(erased.ticketId()).isEqualTo(stored.ticketId());
        assertThat(erased.consumedAt()).isEqualTo(stored.consumedAt());
        assertThat(actions.findById(action.id()).orElseThrow().status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
    }


    @Test
    @DisplayName("대화를 정리한 뒤 승인한 카드가 남긴 작업 기록의 원문도 다음 정리가 지우고 줄은 남긴다")
    void erasesWorkLogRawOfCardApprovedAfterPurge() {
        var pending = request();
        var origin = action(pending);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", origin.originExecutionId());
        // 대화를 지우면 승인 대기를 바로 거절한다. 거절하기 전에 정리와 승인이 먼저 닿은 순서를 보려고 지운 시각만 적는다
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", now, origin.conversationId());
        purger.purgeDue(now);
        assertThat(action(pending).status()).as("열린 승인 줄은 대화 정리가 남긴다").isEqualTo(ActionStatus.PENDING);

        assertThat(publicApproval.approve(user, pending.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        String key = "connector-card:" + pending.actionId();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_log WHERE source_key = ? AND raw_sealed IS NOT NULL", Long.class, key))
            .isOne();

        purger.purgeDue(now);
        var row = jdbc.queryForMap("SELECT raw_sealed, raw_erased_at, result FROM work_log WHERE source_key = ?", key);
        assertThat(row.get("raw_sealed")).isNull();
        assertThat(row.get("raw_erased_at")).isNotNull();
        assertThat(row.get("result")).isEqualTo("DONE");
    }


    @Test
    @DisplayName("당일 성공 구매의 본문은 하루 상한 계산에 쓰이지 않아 대화 purge 때 지우고, 넘기기의 멈춤 설명과 비서 글도 함께 지운다")
    void erasesSucceededPurchaseBodyOnConversationPurge() {
        var pending = request();
        assertThat(publicApproval.approve(user, pending.actionId(), null, false).status()).isEqualTo(ActionStatus.SUCCEEDED);
        var action = action(pending);
        var stored = contents.findById(action.id()).orElseThrow();
        assertThat(stored.executionArgsJson()).isNotNull();

        jdbc.update("UPDATE connector_action SET risk = 'PURCHASE', handoff_note = 'sealed-note', handoff_note_key_id = 1, "
            + "handoff_guide = 'sealed-guide', handoff_guide_key_id = 1 WHERE id = ?",
            action.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", action.originExecutionId());
        chat.delete(user, action.conversationId());

        assertThat(purger.purgeDue(now)).isPositive();
        var erased = contents.findById(action.id()).orElseThrow();
        assertThat(erased.executionArgsJson()).isNull();
        assertThat(erased.summaryJson()).isNull();
        assertThat(erased.scopeJson()).isNull();
        assertThat(erased.contentKeyId()).isNull();
        assertThat(actions.findById(action.id()).orElseThrow().bodyErasedAt()).isEqualTo(now);
        assertThat(jdbc.queryForMap("SELECT handoff_note, handoff_note_key_id FROM connector_action WHERE id = ?", action.id()))
            .as("비서가 적은 멈춤 설명과 key 참조도 함께 지운다").containsEntry("HANDOFF_NOTE", null).containsEntry("HANDOFF_NOTE_KEY_ID", null);
        assertThat(jdbc.queryForMap("SELECT handoff_guide, handoff_guide_key_id FROM connector_action WHERE id = ?", action.id()))
            .as("넘겨받은 화면의 비서 글과 key 참조도 함께 지운다").containsEntry("HANDOFF_GUIDE", null).containsEntry("HANDOFF_GUIDE_KEY_ID", null);
    }
}
