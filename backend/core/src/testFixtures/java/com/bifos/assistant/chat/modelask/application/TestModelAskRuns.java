package com.bifos.assistant.chat.modelask.application;

import static org.mockito.Mockito.mock;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.JudgmentSessionCleanup;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 서비스를 직접 만드는 테스트가 모델에게 한 번 묻는 실행을 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestModelAskRuns {

    /** 화면 판단과 답 중 글 판단이 쓰는 대역이다. 다른 물음이면 {@link #none()} 이다. */
    public record Judging(AgentProfileChanges changes, MidTurnJudgeExecutions midTurnRows, LoginJudgeExecutions loginMarks, JudgmentSessionCleanup cleanup) {

        public static Judging none() {
            return new Judging(mock(AgentProfileChanges.class), mock(MidTurnJudgeExecutions.class), mock(LoginJudgeExecutions.class),
                mock(JudgmentSessionCleanup.class));
        }
    }


    /** 요약, 추천 질문, 뜻 판정처럼 원래 실행 없이 도는 물음의 실행이다. */
    public static ModelAskRuns of(
        AgentRuntimes runtimes, UserExecutionLimiter limiter, ExecutionRecorder recorder, ModelTierService tiers, ModelExecutionStart starts,
        PersonalRunFailures personalFailures) {
        return of(runtimes, limiter, recorder, tiers, starts, personalFailures, mock(LostRunRelease.class), mock(DeployIntake.class), Judging.none());
    }


    public static ModelAskRuns of(
        AgentRuntimes runtimes, UserExecutionLimiter limiter, ExecutionRecorder recorder, ModelTierService tiers, ModelExecutionStart starts,
        PersonalRunFailures personalFailures, LostRunRelease lostRuns, DeployIntake intake, Judging judging) {
        ObjectProvider<ExecutionRecorder> recorders = new StaticListableBeanFactory(Map.of("recorder", recorder)).getBeanProvider(ExecutionRecorder.class);
        return new ModelAskRuns(
            new ModelAskRows(judging.changes(), tiers, starts, recorders, judging.midTurnRows(), judging.loginMarks()),
            new ModelAskSubmission(runtimes, limiter, recorders, new TrackingBackgroundTasks()),
            tiers, personalFailures, lostRuns, intake, recorders, judging.cleanup());
    }
}
