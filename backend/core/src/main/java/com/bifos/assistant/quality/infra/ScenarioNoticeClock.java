package com.bifos.assistant.quality.infra;

import com.bifos.assistant.task.application.port.EvaluationNoticeClock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 시나리오의 {@code task} 단계가 평가 작업 하나에 넣은 시각을 들고 있다(docs/features/admin/scenario-checks/flow.md 의 "작업 단계").
 *
 * <p>실행기가 평가 사용자 소유로 막 만든 작업 번호에만 등록하고 단계가 끝나면 지운다. 메모리에 두므로 서버가 다시 뜨면 비어 실제 시각으로 돌아간다. 등록하지
 * 않은 작업은 늘 비어 있어 일반 사용자와 배포 뒤 확인의 알림은 바뀌지 않는다.
 */
@Component
public class ScenarioNoticeClock implements EvaluationNoticeClock {

    private final Map<Long, Instant> registered = new ConcurrentHashMap<>();


    @Override
    public Optional<Instant> noticeNow(Long taskId) {
        return taskId == null ? Optional.empty() : Optional.ofNullable(registered.get(taskId));
    }


    /** 그 평가 작업의 셸 사용 알림이 지금으로 볼 시각을 둔다. */
    public void register(Long taskId, Instant now) {
        registered.put(taskId, now);
    }


    /** 둔 시각을 지운다. 단계가 끝나면 결과와 관계없이 부른다. */
    public void clear(Long taskId) {
        registered.remove(taskId);
    }
}
