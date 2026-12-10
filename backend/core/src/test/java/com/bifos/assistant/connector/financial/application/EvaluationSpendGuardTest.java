package com.bifos.assistant.connector.financial.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 평가 전용 사용자의 구매와 금융 승인 판정을 본다(docs/features/admin/evaluation-user-access/design.md 의 「구매와 금융 승인」). */
class EvaluationSpendGuardTest {

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final EvaluationSpendGuard guard = new EvaluationSpendGuard(users);


    @BeforeEach
    void setUp() {
        AppUser evaluation = AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
        ReflectionTestUtils.setField(evaluation, "evaluation", true);
        when(users.findById(7L)).thenReturn(Optional.of(evaluation));
        when(users.findById(8L)).thenReturn(Optional.of(AppUser.of("mom@example.com", "엄마", 1L, UserRole.MEMBER)));
    }


    @Test
    @DisplayName("평가 전용 사용자는 EVALUATION_SPEND_FORBIDDEN 이고 사람과 없는 사용자는 통과한다")
    void requiresHuman() {
        assertThatThrownBy(() -> guard.requireHuman(7L))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.EVALUATION_SPEND_FORBIDDEN);
        assertThatCode(() -> guard.requireHuman(8L)).doesNotThrowAnyException();
        assertThatCode(() -> guard.requireHuman(9L)).doesNotThrowAnyException();
    }


    @ParameterizedTest
    @EnumSource(ToolRisk.class)
    @DisplayName("구매와 금융 위험도의 줄만 평가 전용 사용자에게 막히고 사람에게는 어느 줄도 막히지 않는다")
    void forbidsOnlySpendingRowsOfEvaluationUser(ToolRisk risk) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.risk()).thenReturn(risk);
        boolean spending = risk == ToolRisk.FINANCIAL || risk == ToolRisk.PURCHASE;

        assertThat(EvaluationSpendGuard.spends(action)).isEqualTo(spending);
        assertThat(guard.forbids(7L, action)).isEqualTo(spending);
        assertThat(guard.forbids(8L, action)).isFalse();
    }
}
