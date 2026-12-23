package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.model.domain.ModelChoice;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 모델을 고정해 도는 평가 문항과 배포 뒤 확인의 대화와 그 모델이다(docs/features/admin/agent-quality/design.md 의 「모델을 고정한 평가」).
 *
 * <p>평가 실행기가 문항 대화를 열 때 넣고 문항을 비운 뒤 뺀다. {@link ModelTierService} 는 고정된 대화의 모든 실행(사용자 turn, 자동 turn, 맡긴 실행,
 * 대화 요약)을 단계와 범주 대신 이 값으로 돌린다. 그룹 단계표를 바꾸지 않으므로 사람의 대화는 영향을 받지 않는다.
 * 관리자가 모델을 정한 배포 뒤 확인도 자기 대화를 같은 방법으로 고정한다.
 *
 * <p>메모리에만 둔다. 재기동하면 도는 평가는 {@code INTERRUPTED} 로 끝나 그 대화에 다시 보내지 않으므로 잃어도 된다.
 */
@Component
public class EvaluationModelPins {

    private final Map<Long, ModelChoice> pins = new ConcurrentHashMap<>();


    /** 그 대화의 실행을 이 모델로 고정한다. provider 와 모델이 모두 있어야 한다. */
    public void pin(Long conversationId, ModelChoice choice) {
        Objects.requireNonNull(conversationId, "conversationId");
        if (choice == null || choice.usesDefaultModel()) {
            throw new IllegalArgumentException("a pinned model needs both provider and model");
        }
        pins.put(conversationId, choice);
    }


    public void release(Long conversationId) {
        if (conversationId != null) {
            pins.remove(conversationId);
        }
    }


    public Optional<ModelChoice> find(Long conversationId) {
        return conversationId == null ? Optional.empty() : Optional.ofNullable(pins.get(conversationId));
    }
}
