package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 살펴보기 한 번에서 종류마다 다른 일이다. 여는 쪽이 살펴보기마다 새로 만들고, 그 종류만 쓰는 재료는 구현이 갖는다.
 *
 * <p>자리 확인, 줄 저장, 실행 시작은 {@code ProactiveCheckService} 가, 실행과 닫기는 {@code ProactiveCheckRunner} 가, 상한과 줄에 적을 값은 {@code ProactiveCheckRun} 이 모든 종류에 같게 한다.
 */
public interface CheckKind {

    String STOPPED_NOTICE = "살펴보기를 멈췄어요";
    String FAILED_NOTICE = "살펴보기를 끝내지 못했어요. 잠시 뒤 다시 눌러 주세요";


    CheckTrigger trigger();


    /** 새 점검 자리 대신 기본 대화에서 도는가. */
    default boolean inRoom() {
        return false;
    }


    /** 이번에 맡길 수 있는 에이전트다. */
    default List<Delegate> delegates() {
        return List.of();
    }


    /**
     * 여는 자리의 잠금 안에서 겹친 시작인지 본다.
     *
     * @param running 그 사용자와 에이전트의 다른 살펴보기가 돌고 있는가
     */
    default boolean busy(Long userId, BooleanSupplier running) {
        return running.getAsBoolean();
    }


    /**
     * 이 살펴보기의 글을 만든 지시문 한 벌이다. 공통 지침도 같은 한 벌로 만들어 실행 기록의 판이 하나가 된다. 글을 아직 DB 로 옮기지 않은 종류는 null 이다
     * (ADR-20261226 / instructions-in-db).
     */
    default InstructionSet instructionSet() {
        return null;
    }


    /** 이 종류의 Control Plane 지시다. */
    String instructions(ProactiveCheck check);


    /** 이 종류의 입력 글이다. 살펴보기 한 번에 한 번만 부른다. */
    String input(ProactiveCheck check, CheckNow now);


    /** 모델의 마지막 답을 받아 대화에 남길 글과 결과를 정한다. */
    CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output);


    /** 답 메시지를 저장한 뒤, 끝난 줄을 적기 전에 부른다. */
    default void answerSaved(ProactiveCheck check) {
    }


    /** 성공, 멈춤, 실패 모두 끝난 줄을 저장하기 바로 전에 부른다. 던지지 않는다. */
    default void closing(ProactiveCheck check) {
    }


    /** 끝까지 답한 줄과 한 트랜잭션에서 적을 짚은 일이다. 없으면 null 이고 줄만 저장한다. */
    default ResumeItems resumeItems(ProactiveCheck check) {
        return null;
    }


    /** 돌아온 turn 의 끝난 줄을 적은 뒤에 부른다. */
    default void ended(ProactiveCheck check) {
    }


    /** 상한이 아닌 까닭으로 멈췄을 때의 알림 줄이다. 알림 줄을 남기지 않는 계기면 쓰지 않는다. */
    default String stoppedNotice() {
        return STOPPED_NOTICE;
    }


    /** 실패했을 때의 알림 줄이다. 알림 줄을 남기지 않는 계기면 쓰지 않는다. */
    default String failedNotice() {
        return FAILED_NOTICE;
    }
}
