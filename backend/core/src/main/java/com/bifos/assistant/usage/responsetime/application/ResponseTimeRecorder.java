package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.responsetime.domain.PrepBreakdown;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.IntSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대화 실행의 응답 시간 칸을 적는다(응답 시간 추이 설계 「PR1에서 대화 실행을 기록한다」).
 *
 * <p>칸마다 한 번만 적고 앞 값을 덮지 않는다. 측정을 열지 않은 실행에는 아무것도 적지 않는다. 답 저장 시각 말고는 따로 된 트랜잭션에서 적고, 실패해도
 * 경고 로그만 남겨 turn 을 막지 않는다. 같은 트랜잭션에서 실패하면 부른 쪽의 트랜잭션까지 되돌림 표시가 붙기 때문이다. 측정 때문에 사용자의 답이 늦거나
 * 실패하면 안 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResponseTimeRecorder {

    /** 지금 측정의 버전이다. 정의가 바뀌면 올려 앞 실행과 섞이지 않게 한다. */
    public static final int VERSION = 1;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResponseTimeRepository records;
    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final Clock clock;


    /** 사람이 보낸 turn 의 측정을 연다. 평가 전용 사용자의 실행이면 평가 범위로 연다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void open(Long executionId, Instant startedAt) {
        write("open", executionId, () -> records.open(executionId, VERSION, startedAt));
    }


    /** 평가 전용 사용자의 실행일 때만 측정을 연다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void openEvaluation(Long executionId, Instant startedAt) {
        write("openEvaluation", executionId, () -> records.openEvaluation(executionId, VERSION, startedAt));
    }


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void firstDisplay(Long executionId, Instant at) {
        write("firstDisplay", executionId, () -> records.markFirstDisplay(executionId, at));
    }


    /** 맡긴 실행의 카드를 처음 화면에 낸 때를 그 일을 맡긴 부모 실행의 첫 표시 후보로 적는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void firstDisplayOfParent(Long delegatedExecutionId, Instant at) {
        write("firstDisplayOfParent", delegatedExecutionId,
            () -> records.findParentId(delegatedExecutionId).map(parent -> records.markFirstDisplay(parent, at)).orElse(0));
    }


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void firstAnswer(Long executionId, Instant at) {
        write("firstAnswer", executionId, () -> records.markFirstAnswer(executionId, at));
    }


    /**
     * 성공한 답을 저장한 시각이다. 답 저장과 같은 트랜잭션에서 부른다. 다른 칸과 달리 실패를 삼키지 않는다. 답과 답 저장 시각은 함께 남거나 함께 남지
     * 않아야 답 저장에 실패한 실행을 완료로 세지 않는다.
     */
    @Transactional
    public void answered(Long executionId, Instant at) {
        records.markAnswered(executionId, at);
    }


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void prep(Long executionId, PrepBreakdown breakdown) {
        write("prep", executionId, () -> records.recordPrep(executionId, JSON.writeValueAsString(breakdown)));
    }


    /**
     * 보낸 지침의 지문과 절별 글자 수를 실행에 한 번 적는다. 실행 줄을 잠그고 모델 왕복 줄과 같은 음수 번호를 쓴다.
     *
     * <p>엔티티 저장이 실패하면 트랜잭션에 되돌림 표시가 붙어 이 메서드 안에서 삼킬 수 없다. 부르는 쪽이 이 메서드 전체를 감싸 삼킨다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void instructions(Long executionId, SentInstructions sent) {
        if (executions.lockById(executionId).isEmpty()
            || !events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(List.of(executionId), ExecutionEventType.INSTRUCTIONS_SENT).isEmpty()) {
            return;
        }
        int sequence = events.firstNegativeSequence(executionId);
        for (String detail : sent.details(ExecutionEvent.DETAIL_LIMIT)) {
            events.save(ExecutionEvent.instructionsSent(executionId, --sequence, detail, clock.instant()));
        }
    }


    private static void write(String what, Long executionId, IntSupplier update) {
        if (executionId == null) {
            return;
        }
        try {
            update.getAsInt();
        } catch (RuntimeException ex) {
            log.warn("응답 시간을 적지 못했다 what={} executionId={}", what, executionId, ex);
        }
    }
}
