package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.usage.responsetime.domain.PrepBreakdown;
import com.bifos.assistant.usage.responsetime.infra.ResponseTimeRepository;
import java.time.Instant;
import java.util.function.IntSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화 실행의 응답 시간 칸을 적는다(응답 시간 추이 설계 「PR1에서 대화 실행을 기록한다」).
 *
 * <p>칸마다 한 번만 적고 앞 값을 덮지 않는다. 측정을 열지 않은 실행에는 아무것도 적지 않는다. 기록이 실패해도 경고 로그만 남기고 turn 을 막지 않는다.
 * 측정 때문에 사용자의 답이 늦거나 실패하면 안 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResponseTimeRecorder {

    /** 지금 측정의 버전이다. 정의가 바뀌면 올려 앞 실행과 섞이지 않게 한다. */
    public static final int VERSION = 1;

    private final ResponseTimeRepository records;


    /** 사람이 보낸 turn 의 측정을 연다. 평가 전용 사용자의 실행이면 평가 범위로 연다. */
    @Transactional
    public void open(Long executionId, Instant startedAt) {
        write("open", executionId, () -> records.open(executionId, VERSION, startedAt));
    }


    /** 평가 전용 사용자의 실행일 때만 측정을 연다. */
    @Transactional
    public void openEvaluation(Long executionId, Instant startedAt) {
        write("openEvaluation", executionId, () -> records.openEvaluation(executionId, VERSION, startedAt));
    }


    @Transactional
    public void firstDisplay(Long executionId, Instant at) {
        write("firstDisplay", executionId, () -> records.markFirstDisplay(executionId, at));
    }


    /** 맡긴 실행의 카드를 처음 화면에 낸 때를 그 일을 맡긴 부모 실행의 첫 표시 후보로 적는다. */
    @Transactional
    public void firstDisplayOfParent(Long delegatedExecutionId, Instant at) {
        write("firstDisplayOfParent", delegatedExecutionId,
            () -> records.findParentId(delegatedExecutionId).map(parent -> records.markFirstDisplay(parent, at)).orElse(0));
    }


    @Transactional
    public void firstAnswer(Long executionId, Instant at) {
        write("firstAnswer", executionId, () -> records.markFirstAnswer(executionId, at));
    }


    /** 성공한 답을 저장한 시각이다. 답 저장과 같은 트랜잭션에서 부른다. */
    @Transactional
    public void answered(Long executionId, Instant at) {
        write("answered", executionId, () -> records.markAnswered(executionId, at));
    }


    @Transactional
    public void prep(Long executionId, PrepBreakdown breakdown) {
        write("prep", executionId, () -> records.recordPrep(executionId, breakdown.json()));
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
