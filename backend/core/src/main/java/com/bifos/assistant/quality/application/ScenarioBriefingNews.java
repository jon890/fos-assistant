package com.bifos.assistant.quality.application;

import com.bifos.assistant.task.application.port.EvaluationBriefingNews;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 시나리오가 평가 전용 사용자의 아침 브리핑에 넣을 가상 소식을 들고 있다(docs/features/admin/scenario-checks/flow.md 의 「브리핑 단계」).
 *
 * <p>설치 전체에 시나리오 하나만 도는 실행 슬롯을 전제로 메모리에 둔다. 서버가 다시 뜨면 비어, 남은 발화는 가상 소식 없이 건너뛴다. 준비하지 않은 사용자는 늘 빈 목록이라
 * 일반 사용자의 브리핑 입력은 바뀌지 않는다.
 */
@Component
public class ScenarioBriefingNews implements EvaluationBriefingNews {

    private final Map<Long, List<String>> prepared = new ConcurrentHashMap<>();


    @Override
    public List<String> lines(Long userId) {
        return userId == null ? List.of() : prepared.getOrDefault(userId, List.of());
    }


    /** 평가 전용 사용자의 다음 브리핑에 넣을 소식을 둔다. 앞에 둔 것은 바꾼다. */
    public void prepare(Long evaluationUserId, List<String> lines) {
        prepared.put(evaluationUserId, List.copyOf(lines));
    }


    /** 둔 소식을 비운다. 브리핑 단계가 끝나면 부른다. */
    public void clear(Long evaluationUserId) {
        prepared.remove(evaluationUserId);
    }
}
