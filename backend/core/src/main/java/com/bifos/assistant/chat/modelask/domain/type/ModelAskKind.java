package com.bifos.assistant.chat.modelask.domain.type;

import com.bifos.assistant.runtime.domain.RunWait;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * 모델에게 한 번 묻는 자리다. 자리마다 다른 시간 제한, 결과를 받지 못한 실행의 정리, 실행 줄에 적는 실패 코드를 여기 한 곳에서 정한다. 묻는 순서는 모두 같고
 * {@code ModelAskRuns} 가 갖는다.
 */
@Getter
@Accessors(fluent = true)
public enum ModelAskKind {
    /** 로그인, 결제, 주문 화면 판단. 끝난 판단의 Hermes 기록은 결과를 받았을 때만 바로 지운다. */
    LOGIN_JUDGE(RunWait.LOGIN_JUDGMENT, UnfinishedRun.HOLD_SLOT, null, "LOGIN_JUDGE_FAILED", null, null,
        Habit.CHECKS_HIDDEN_MODEL, Habit.PURGES_WHEN_ANSWERED),
    /** 답 중에 보낸 글의 의도 판단. 부르는 쪽이 더 짧은 상한을 준다. */
    MID_TURN_JUDGE(RunWait.LOGIN_JUDGMENT, UnfinishedRun.STOP, "HERMES_ERROR", "HERMES_ERROR", null, null,
        Habit.CHECKS_HIDDEN_MODEL, Habit.PURGES_WHEN_SUBMITTED),
    /** 날이 바뀐 대화방의 요약. 대화가 고른 모델로 돌아 숨김을 다시 보지 않는다. */
    ROOM_SUMMARY(RunWait.CONVERSATION, UnfinishedRun.HOLD_SLOT, null, "ROOM_SUMMARY_FAILED", "ROOM_SUMMARY_FAILED", "room-summary",
        Habit.RELEASES_LOST_RUNS, Habit.FAILS_ON_BLANK, Habit.HANDLES_PERSONAL_FAILURE),
    /** 추천 질문 만들기. */
    STARTER_SUGGESTION(RunWait.CONVERSATION, UnfinishedRun.HOLD_SLOT, null, "STARTER_GENERATION_FAILED", "STARTER_OUTPUT_INVALID", "starter-suggestion",
        Habit.CHECKS_HIDDEN_MODEL, Habit.HANDLES_PERSONAL_FAILURE, Habit.NAMES_BLOCKED_PROVIDER, Habit.UNREADABLE_WITHOUT_CHOICE,
        Habit.KEEPS_ANSWER_WHEN_UNSAVED),
    /** 품질 평가의 뜻 판정. */
    MEANING_JUDGE(RunWait.CONVERSATION, UnfinishedRun.STOP, null, "SCENARIO_JUDGE_INVALID", "SCENARIO_JUDGE_INVALID", null,
        Habit.CHECKS_HIDDEN_MODEL, Habit.HANDLES_PERSONAL_FAILURE, Habit.MARKS_SUBMITTED);


    /** 자리마다 하거나 하지 않는 일이다. */
    public enum Habit {
        /** 공용 범주면 그룹이 숨긴 모델인지 보내기 전에 본다. 개인 구독 범주는 숨김 대상이 아니다 */
        CHECKS_HIDDEN_MODEL,
        /** 보내기 전에 같은 session 을 막고 있을 수 있는 잃은 실행을 푼다 */
        RELEASES_LOST_RUNS,
        /** 보내기 직전 시각을 실행 줄에 적는다 */
        MARKS_SUBMITTED,
        /** 성공했어도 답이 비었으면 실패로 끝난 실행처럼 다룬다 */
        FAILS_ON_BLANK,
        /** 실패로 끝난 실행을 개인 구독 실패 처리에 넘긴다 */
        HANDLES_PERSONAL_FAILURE,
        /** provider 계정이 막힌 실패를 종료 상태 대신 {@code PROVIDER_BLOCKED} 로 적는다 */
        NAMES_BLOCKED_PROVIDER,
        /** 읽지 못한 답의 실행 줄에는 고른 모델을 넘기지 않는다 */
        UNREADABLE_WITHOUT_CHOICE,
        /** 답을 읽었으면 실행 줄을 끝내지 못해도 답을 쓴다 */
        KEEPS_ANSWER_WHEN_UNSAVED,
        /** 결과를 받았으면 그 실행의 Hermes 기록을 바로 지운다 */
        PURGES_WHEN_ANSWERED,
        /** 보냈으면 결과를 받지 못했어도 그 실행의 Hermes 기록을 바로 지운다 */
        PURGES_WHEN_SUBMITTED
    }


    /** 런타임이 결과를 기다리는 한도 */
    private final RunWait runWait;
    /** 보냈지만 결과를 받지 못한 실행의 정리 */
    private final UnfinishedRun unfinished;
    /** 실패로 끝난 실행의 코드. null 이면 런타임이 적은 종료 상태를 대문자로 쓴다 */
    private final String failedRunCode;
    /** 오류 코드가 없는 예외로 끝났을 때의 코드 */
    private final String errorCode;
    /** 답을 읽지 못했을 때의 코드. null 이면 답을 읽지 못해도 실행은 성공이고, 읽은 값이 쓸 만한지는 부르는 쪽이 본다 */
    private final String unreadableCode;
    /** 배포 중 제출을 막는 마지막 확인에 남길 이름. null 이면 확인하지 않는다 */
    private final String submitLabel;
    @Getter(AccessLevel.NONE)
    private final Set<Habit> habits;


    ModelAskKind(
        RunWait runWait, UnfinishedRun unfinished, String failedRunCode, String errorCode, String unreadableCode, String submitLabel, Habit... habits) {
        this.runWait = runWait;
        this.unfinished = unfinished;
        this.failedRunCode = failedRunCode;
        this.errorCode = errorCode;
        this.unreadableCode = unreadableCode;
        this.submitLabel = submitLabel;
        this.habits = Set.of(habits);
    }


    public boolean has(Habit habit) {
        return habits.contains(habit);
    }
}
