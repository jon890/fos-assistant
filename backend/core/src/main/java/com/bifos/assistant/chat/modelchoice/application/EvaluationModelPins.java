package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession;
import com.bifos.assistant.model.domain.ModelChoice;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 모델을 고정해 도는 평가 문항과 배포 뒤 확인의 대화와 그 모델이다(docs/features/admin/agent-quality/design.md 의 「모델을 고정한 평가」).
 *
 * <p>고정한 모델은 평가 대화의 자리({@link EvaluationSession})에 있다. 실행기가 대화를 열 때 적고, 비우면 함께 없어진다. {@link ModelTierService} 는
 * 고정된 대화의 모든 실행(사용자 turn, 자동 turn, 맡긴 실행, 대화 요약)을 단계와 범주 대신 이 값으로 돌린다. 그룹 단계표를 바꾸지 않으므로 사람의 대화는
 * 영향을 받지 않는다. 서버가 다시 떠도 남아, 비우기 전에 늦게 도는 실행도 같은 모델로 돈다.
 */
@Component
@RequiredArgsConstructor
public class EvaluationModelPins {

    private final EvaluationSessions sessions;


    public Optional<ModelChoice> find(Long conversationId) {
        return conversationId == null ? Optional.empty() : sessions.find(conversationId).flatMap(EvaluationSession::pinned);
    }
}
