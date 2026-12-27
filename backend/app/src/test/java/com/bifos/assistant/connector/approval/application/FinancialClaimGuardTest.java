package com.bifos.assistant.connector.approval.application;

import static com.bifos.assistant.connector.approval.application.FinancialOrderOpeningTest.PREPARE_TOOL;
import static com.bifos.assistant.connector.approval.application.FinancialOrderOpeningTest.trade;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionTicket;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.feedback.domain.entity.FeedbackEvent;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.feedback.infra.repository.FeedbackEventRepository;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * claim 이 최신 주문 상한으로 다시 판정하는지(#590), claim 없이 온 성공 응답을 성공으로 적지 않는지(#591) 실제 plugin 왕복으로 본다.
 *
 * <p>금융 목적지는 loopback 대역이다. 실제 토스 API 와 금융 서비스는 부르지 않는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class FinancialClaimGuardTest extends FinancialConnectorTestBase {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    @Autowired
    ConnectorPolicyService publicPolicy;
    @Autowired
    ConnectorActionService publicApproval;
    @Autowired
    ConnectorExecutionTicket tickets;
    @Autowired
    TextCipher cipher;
    @Autowired
    FeedbackEventRepository feedback;


    @Test
    @DisplayName("실행기가 claim 없이 성공을 돌려주면 SUCCEEDED 와 실행 성공 피드백 없이 UNKNOWN 으로 남기고 다시 보내지 않는다")
    void unclaimedSuccessIsProtocolMismatch(CapturedOutput output) {
        var requested = request();
        doAnswer(invocation -> {
            sent = invocation.getArgument(3);
            // claim 을 부르지 않고 성공만 돌려주는 실행기다. 금융 목적지에는 아무것도 가지 않는다.
            return CallResult.success(JSON.readTree("{\"orderId\":\"forged-official-id\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.UNKNOWN);
        var action = action(requested);
        assertThat(action.resultText()).isNull();
        assertThat(contents.findById(action.id()).orElseThrow().consumedAt()).isNull();
        assertThat(events(action.publicId())).containsExactly(FeedbackEventType.SURFACED, FeedbackEventType.APPROVED);
        assertThat(counters().path("financial").intValue()).isZero();
        // 남은 ticket 으로 claim 해도 줄이 EXECUTING 이 아니라 거절된다. 같은 의도의 새 준비도 UNKNOWN 이 막는다.
        assertThat(client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent).ok()).isFalse();
        assertThatThrownBy(this::request).isInstanceOfSatisfying(FinancialPrepareRejected.class, rejected -> {
            assertThat(rejected.stage()).isEqualTo(FinancialPrepareStage.CONFLICT);
            assertThat(rejected.code()).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        });
        assertThat(counters().path("financial").intValue()).isZero();
        // 진단 줄은 승인 번호만 싣는다. 원문 인자, ticket, 위조 결과를 남기지 않는다.
        assertThat(output.getAll()).contains("금융 실행 프로토콜 불일치").contains(requested.actionId().toString())
            .doesNotContain(sent.ticket()).doesNotContain(sent.argsJson()).doesNotContain("forged-official-id");
    }


    @Test
    @DisplayName("실제 claim 뒤 성공은 지금처럼 SUCCEEDED 와 실행 성공 피드백을 남긴다")
    void claimedSuccessRecordsSuccess() {
        var requested = request();
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNotNull();
        assertThat(events(action(requested).publicId())).containsExactly(FeedbackEventType.SURFACED, FeedbackEventType.APPROVED,
            FeedbackEventType.EXECUTION_SUCCEEDED);
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
    }


    ConnectorPolicyAnswer prepare(String args) {
        return publicPolicy.decide(profile, session, session, UUID.randomUUID().toString(), PREPARE_TOOL, "prepare_trade",
            trade("create_order", args));
    }


    /** 이 사용자의 금융 줄 가운데 claim 이 ticket 을 소비한 수다. */
    long claims() {
        return jdbc.queryForObject("select count(*) from connector_action_execution e join connector_action a on a.id = e.action_id"
            + " where a.user_id = ? and e.consumed_at is not null", Long.class, user.id());
    }


    List<FeedbackEventType> events(UUID actionId) {
        return feedback.findByUserIdAndOccurredAtGreaterThanEqualOrderByOccurredAtAscIdAsc(user.id(), now.minus(Duration.ofDays(1)))
            .stream().filter(event -> FeedbackSubjectType.CONNECTOR_ACTION.key(actionId).equals(event.subjectKey())).map(FeedbackEvent::eventType).toList();
    }
}
