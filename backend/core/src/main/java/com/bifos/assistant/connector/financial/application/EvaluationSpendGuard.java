package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 평가 전용 사용자의 구매와 금융 승인을 거절한다(docs/features/admin/evaluation-user-access/design.md 의 「구매와 금융 승인」).
 *
 * <p>평가 전용 사용자 뒤에는 사람이 없어, 결제와 금융 실행은 들어온 길(품질 실행기, 일반 토큰, 웹 세션)과 상관없이 사람만 승인한다. 승인 카드 승인, 판매처
 * 고르기, 최종 결제 승인이 줄의 주인을 확인한 뒤, 브라우저를 켜거나 차례 줄에 서기 전에 부른다. 거절과 취소는 막지 않는다. 평가 표시는 준비 때 한 번 켜고
 * 바뀌지 않으므로 잠그지 않고 읽는다.
 */
@Component
@RequiredArgsConstructor
public class EvaluationSpendGuard {

    private final AppUserRepository users;


    /** 저장 위험도가 구매나 금융인 승인 줄인가. 금융 승인으로 가는 줄이고, 평가 전용 사용자가 승인할 수 없는 줄이다. */
    public static boolean spends(ConnectorAction action) {
        return action.risk() == ToolRisk.FINANCIAL || action.risk() == ToolRisk.PURCHASE;
    }


    /** 평가 전용 사용자면 {@code EVALUATION_SPEND_FORBIDDEN} 을 던진다. */
    public void requireHuman(Long userId) {
        if (evaluation(userId)) {
            throw new ApiException(ErrorCode.EVALUATION_SPEND_FORBIDDEN, "evaluation users cannot approve purchases or financial actions");
        }
    }


    /** 그 사용자가 이 줄을 승인하면 거절되는가. 품질 실행기가 카드를 누르기 전에 묻는다. */
    public boolean forbids(Long userId, ConnectorAction action) {
        return spends(action) && evaluation(userId);
    }


    private boolean evaluation(Long userId) {
        return users.findById(userId).map(AppUser::evaluation).orElse(false);
    }
}
