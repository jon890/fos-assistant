package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot;
import com.bifos.assistant.hermes.application.dto.ConnectorErrorDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorRecovery;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 금융 준비 거절의 단계마다 모델이 받는 답을 본다. 같은 의도 차단, 연결 상태, 준비 도구의 선언된 거절만 까닭을 밝힌다. */
class FinancialPrepareReplyTest {
    private static final Set<FinancialPrepareStage> DISCLOSED = EnumSet.of(FinancialPrepareStage.CONFLICT,
        FinancialPrepareStage.CONFLICT_PENDING, FinancialPrepareStage.CONFLICT_PENDING_ELSEWHERE);
    /** 사용자가 연결 확인으로 풀 수 있는 단계다. 어느 검사인지는 밝히지 않고 같은 안내를 받는다. */
    private static final Set<FinancialPrepareStage> CONNECTION = EnumSet.of(FinancialPrepareStage.BINDING_STATE,
        FinancialPrepareStage.CONNECTION_STATE, FinancialPrepareStage.CONNECTOR_STATE, FinancialPrepareStage.GUARD_STATE,
        FinancialPrepareStage.GUARD_REVISION, FinancialPrepareStage.GUARD_MANIFEST);


    @Test
    @DisplayName("선언 코드가 없으면 같은 의도 차단의 세 단계는 상태를, 연결 상태 단계는 연결 확인 안내를 받고, 조회 실패와 카드 없는 승인 대기를 포함한 나머지는 일반 답을 받는다")
    void onlyIntentConflictsAreDisclosed() {
        for (FinancialPrepareStage stage : FinancialPrepareStage.values()) {
            String message = ConnectorFinancialIntake.rejectedMessage(new FinancialPrepareRejected(stage));
            if (CONNECTION.contains(stage)) {
                assertThat(message).as(stage.code()).isEqualTo(ConnectorFinancialIntake.CONNECTION_NOT_READY_MESSAGE.text());
            } else if (DISCLOSED.contains(stage)) {
                assertThat(message).as(stage.code()).isNotEqualTo(ConnectorFinancialIntake.FINANCIAL_UNAVAILABLE_MESSAGE.text());
            } else {
                assertThat(message).as(stage.code()).isEqualTo(ConnectorFinancialIntake.FINANCIAL_UNAVAILABLE_MESSAGE.text());
            }
        }
        assertThat(ConnectorFinancialIntake.rejectedMessage(new FinancialPrepareRejected(FinancialPrepareStage.CONFLICT_CHECK)))
            .doesNotContain("실행 중");
        assertThat(ConnectorFinancialIntake.rejectedMessage(new IllegalStateException("x")))
            .isEqualTo(ConnectorFinancialIntake.FINANCIAL_UNAVAILABLE_MESSAGE.text());
    }


    @Test
    @DisplayName("준비 도구가 선언된 코드로 거절하면 그 코드와 복구 안내를 밝히고 같은 인자로 다시 부르지 말라고 한다")
    void declaredPrepareRejectionIsDisclosed() {
        String message = ConnectorFinancialIntake.rejectedMessage(new FinancialPrepareRejected(FinancialPrepareStage.PREPARE_TOOL,
            new ConnectorErrorDetail("NAVER_SHOPPING_OPTION_MISMATCH", Map.of(), ConnectorRecovery.FIX_INPUT)));

        assertThat(message)
            .contains("오류 코드: NAVER_SHOPPING_OPTION_MISMATCH")
            .contains("승인 카드를 만들지 않았고")
            .contains("같은 인자로 다시 부르지 않는다")
            .contains(ConnectorFinancialIntake.recoveryLine(ConnectorRecovery.FIX_INPUT))
            .endsWith(ToolFailureText.NEXT_PREFIX
                + "플러그인 스킬에 이 오류 코드의 안내가 있으면 그대로 따르고, 없으면 준비하지 못한 까닭으로 오류 코드를 사용자에게 알린다");
        // 복구 어휘를 선언하지 않은 코드는 코드만 밝힌다.
        assertThat(ConnectorFinancialIntake.rejectedMessage(new FinancialPrepareRejected(FinancialPrepareStage.PREPARE_TOOL,
            new ConnectorErrorDetail("NAVER_SHOPPING_NOT_BUYABLE", Map.of(), null))))
                .contains("오류 코드: NAVER_SHOPPING_NOT_BUYABLE")
                .doesNotContain("복구:");
    }


    @Test
    @DisplayName("연결 화면이 쓰는 여는 종류 값은 금융 준비가 아는 일반 주문과 주문서 준비 종류와 같고 조건주문은 들지 않는다")
    void openedGuardKindsMatchSnapshotKinds() {
        assertThat(ConnectorToolPolicies.OPENED_GUARD_KINDS)
            .containsExactlyInAnyOrder(ConnectorExecutionSnapshot.ORDER, ConnectorExecutionSnapshot.CHECKOUT)
            .doesNotContain(ConnectorExecutionSnapshot.CONDITIONAL);
    }


    @Test
    @DisplayName("막힌 도구 줄의 관리자용 요약은 연결 상태 단계와 선언된 거절 코드만 밝히고 나머지 단계는 비운다")
    void blockNoteDisclosesOnlyConnectionAndDeclaredCode() {
        for (FinancialPrepareStage stage : FinancialPrepareStage.values()) {
            String note = ConnectorFinancialIntake.rejectedNote(new FinancialPrepareRejected(stage));
            if (CONNECTION.contains(stage)) {
                assertThat(note).as(stage.code()).isEqualTo(ConnectorPolicyAnswer.CONNECTION_NOTE);
            } else {
                assertThat(note).as(stage.code()).isNull();
            }
        }
        assertThat(ConnectorFinancialIntake.rejectedNote(new FinancialPrepareRejected(FinancialPrepareStage.PREPARE_TOOL,
            new ConnectorErrorDetail("NAVER_SHOPPING_OPTION_MISMATCH", Map.of(), ConnectorRecovery.FIX_INPUT))))
                .isEqualTo("준비 도구가 거절했다: NAVER_SHOPPING_OPTION_MISMATCH");
        assertThat(ConnectorFinancialIntake.rejectedNote(new IllegalStateException("x"))).isNull();
    }
}
