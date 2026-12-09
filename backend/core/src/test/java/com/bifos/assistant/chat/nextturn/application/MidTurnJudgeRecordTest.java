package com.bifos.assistant.chat.nextturn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Intent;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 답 중 글 판단 로그 한 줄이 번호와 정해진 값만 담고, 실행 기록의 detail 이 설계의 칸을 그대로 갖는지 본다(mid-turn-message 설계 「판단 기록」). */
class MidTurnJudgeRecordTest {

    @Test
    @DisplayName("판단 줄이 있는 판단은 대화와 글 번호, 의도, 반영 결과, 걸린 시간을 남기고 모델이 쓴 중지 대상과 카드 열쇠는 넣지 않는다")
    void recordedJudgeKeepsOnlyFixedValues() {
        MidTurnVerdict verdict = new MidTurnVerdict(Intent.STOP, true, "work-target-글", "card-열쇠-노트북", true, null);

        String line = MidTurnJudgeRecord.summary(7L, 11L, new MidTurnJudged(verdict, 99L, 1234L), "STOP_WORK");

        assertThat(line).isEqualTo("conversationId=7 pendingId=11 executionId=99 recorded=true intent=stop ambiguous=true"
            + " followUp=true applied=STOP_WORK failure=null elapsedMs=1234");
        assertThat(line).doesNotContain("work-target-글", "card-열쇠-노트북");
    }


    @Test
    @DisplayName("멈추지 못해 도는 답에 넣은 판단은 실행 기록과 같이 applied=STEER, failure=STOP_FAILED 로 남긴다")
    void stopFailedIsSteerWithFailure() {
        MidTurnVerdict verdict = new MidTurnVerdict(Intent.STOP, false, "answer", null, false, null);

        String line = MidTurnJudgeRecord.summary(7L, 11L, new MidTurnJudged(verdict, 99L, 50L), "STEER_STOP_FAILED");

        assertThat(line).contains(" applied=STEER ", " failure=STOP_FAILED ");
    }


    @Test
    @DisplayName("판단 줄을 만들기 전에 실패한 판단도 recorded=false 와 실패 사유, 걸린 시간을 남긴다")
    void unrecordedJudgeStillLogsFailure() {
        String line = MidTurnJudgeRecord.summary(7L, 11L, new MidTurnJudged(MidTurnVerdict.failed("PROFILE_NOT_READY"), null, 3L), "STEER");

        assertThat(line).isEqualTo("conversationId=7 pendingId=11 executionId=null recorded=false intent=null ambiguous=false"
            + " followUp=false applied=STEER failure=PROFILE_NOT_READY elapsedMs=3");
    }


    @Test
    @DisplayName("판단 결과가 아예 없으면(반영 중 예외) 값 칸을 비우고 반영 결과만 남긴다")
    void missingJudgeLogsAppliedOnly() {
        String line = MidTurnJudgeRecord.summary(7L, 11L, null, "LATER");

        assertThat(line).isEqualTo("conversationId=7 pendingId=11 executionId=null recorded=false intent=null ambiguous=false"
            + " followUp=false applied=LATER failure=null elapsedMs=null");
    }


    @Test
    @DisplayName("실행 기록의 detail 은 설계의 칸 순서대로 모델 값과 반영 결과를 담고, 멈추지 못한 판단은 STEER 와 STOP_FAILED 로 적는다")
    void detailKeepsDesignKeys() {
        MidTurnVerdict verdict = new MidTurnVerdict(Intent.STOP, false, "answer", null, false, null);

        Map<String, Object> detail = MidTurnJudgeRecord.detail(11L, new MidTurnJudged(verdict, 99L, 50L), MidTurnJudgeRecord.STOP_FAILED_STEER);

        assertThat(detail).containsExactly(entry("pendingId", 11L), entry("intent", "stop"), entry("ambiguous", false), entry("target", "answer"),
            entry("card", null), entry("followUp", false), entry("applied", "STEER"), entry("failure", "STOP_FAILED"), entry("elapsedMs", 50L));
    }

}
