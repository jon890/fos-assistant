package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.infra.UserFirstExecutions;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자의 가장 이른 실행 시작 시각을 읽는다. 완료한 일이 더 거슬러 볼 기록이 있는지 본다(docs/features/agent/work-tree/design.md 의 「완료 열 넓히기(PR1)」). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FirstExecutions {
    private final UserFirstExecutions executions;


    /** 그 사용자의 가장 이른 실행 시작 시각이다. 실행이 없으면 비어 있다. */
    public Optional<Instant> startedAt(Long userId) {
        return Optional.ofNullable(executions.findFirstStartedAt(userId));
    }
}
