package com.bifos.assistant.worklog.application;

import com.bifos.assistant.worklog.application.dto.SettledWorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.infra.WorkLogRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 작업 기록을 패키지 밖에 읽어 준다. 쓰지 않는다. 원문은 내지 않는다. */
@Service
@RequiredArgsConstructor
public class WorkLogReads {
    /** 완료한 일에 담는 종류다. 셸 명령과 파일 쓰기, 비밀값 꺼내기는 일의 결과가 아니라 수단이라 뺀다(todo-screen 스펙 DECISION19). */
    private static final Set<WorkLogKind> WRITES = Set.of(WorkLogKind.WRITE, WorkLogKind.SEND, WorkLogKind.BROWSER);

    /**
     * 결과 시각에는 색인이 없어 일어난 시각 색인({@code idx_work_log_user_occurred})으로 넓게 읽는 폭이다. 일어난 지 이보다 오래 지나 결과가 찬
     * 줄은 빠지지만 드물고, 작업 기록 화면에는 남는다.
     */
    static final Duration CREATED_WINDOW = Duration.ofDays(7);

    private final WorkLogRepository logs;


    /** 결과가 {@code [from, to)} 에 찬 쓰기, 보내기, 화면 조작 줄이다. 결과가 빈(확인 중) 줄은 들지 않는다. */
    @Transactional(readOnly = true)
    public List<SettledWorkLog> settledWrites(Long userId, Instant from, Instant to) {
        return logs.findSettled(userId, WRITES, from.minus(CREATED_WINDOW), from, to).stream()
            .map(log -> new SettledWorkLog(log.publicId(), log.executionId(), log.conversationPublicId(), log.kind(), log.target(),
                log.summary(), log.sourceKey(), log.result(), log.resultAt()))
            .toList();
    }


    /**
     * 그 실행들이 남긴 쓰기, 보내기, 화면 조작 줄 수다. 작업 기록은 쓰기를 실행하기 직전에 커밋되므로 실행된 쓰기는 이 수에 든다. 평가 시나리오가 아침 브리핑
     * 트리의 쓰기 0건을 판정할 때 쓴다(docs/features/admin/scenario-checks/design.md 의 "아침 브리핑의 쓰기 0건").
     */
    @Transactional(readOnly = true)
    public long writesOf(Collection<Long> executionIds) {
        return executionIds.isEmpty() ? 0 : logs.countByExecutionIdInAndKindIn(executionIds, WRITES);
    }
}
