package com.bifos.assistant.quality.startup.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.application.DeployCheckCleaner;
import com.bifos.assistant.quality.application.DeployCheckRuns;
import com.bifos.assistant.quality.application.EvalCleaner;
import com.bifos.assistant.quality.application.EvalRuns;
import com.bifos.assistant.quality.application.QualityModelCalls;
import com.bifos.assistant.quality.liverun.application.service.LiveQualityRuns;
import com.bifos.assistant.quality.question.application.service.EvalDefinitionDeploy;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.task.application.TaskRunRecovery;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.Order;

/** 기동과 따로 평가 DB 에 붙는 것을 본다. */
class EvalStartupTest {

    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final EvalDefinitionDeploy definitions = mock(EvalDefinitionDeploy.class);
    private final DeployCheckCleaner deployCheckCleaner = mock(DeployCheckCleaner.class);
    private final LiveQualityRuns live = mock(LiveQualityRuns.class);


    @Test
    @DisplayName("평가 DB 주소가 없으면 기동 때도 간격마다도 접속을 시작하지 않는다")
    void doesNothingWithoutUrl() {
        EvalDatabase database = EvalTestDatabase.at("");
        EvalStartup startup = startup(database);

        startup.afterStart();
        startup.connectInBackground();

        verifyNoInteractions(background);
        assertThat(database.open()).isFalse();
    }


    @Test
    @DisplayName("앞 확인이 남긴 예약 작업은 평가 DB 없이도, 발화기를 여는 기동 정리보다 먼저 치운다")
    void archivesLeftTasksBeforeTasksFire() throws NoSuchMethodException {
        startup(EvalTestDatabase.at("")).archiveLeftTasks();

        verify(deployCheckCleaner).archiveLeftTasks();
        assertThat(EvalStartup.class.getMethod("archiveLeftTasks").getAnnotation(Order.class).value())
            .isLessThan(TaskRunRecovery.class.getMethod("onReady").getAnnotation(Order.class).value());
    }


    @Test
    @DisplayName("이 서버의 실행기가 아직 돌면 다시 붙지 않고, 끝난 뒤의 간격에 붙는다")
    void waitsForLiveRunners() {
        runInline();
        EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());
        EvalStartup startup = startup(database);
        when(live.any()).thenReturn(true);

        startup.connectInBackground();

        assertThat(database.open()).isFalse();
        verifyNoInteractions(deployCheckCleaner);

        when(live.any()).thenReturn(false);
        startup.connectInBackground();

        assertThat(database.open()).isTrue();
        verify(deployCheckCleaner).cleanInterrupted();
        database.destroy();
    }


    @Test
    @DisplayName("평가 DB 에 닿지 못해도 기동은 오류 없이 끝나고 닫힌 채 다음 간격을 기다린다")
    void survivesUnreachable() {
        runInline();
        EvalDatabase database = EvalTestDatabase.at("jdbc:h2:tcp://127.0.0.1:1/none");

        assertThatCode(startup(database)::afterStart).doesNotThrowAnyException();

        assertThat(database.open()).isFalse();
        database.destroy();
    }


    @Test
    @DisplayName("닿으면 표를 만들고 열며, 연 뒤에는 간격이 와도 다시 접속하지 않는다")
    void connectsOnce() {
        runInline();
        EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());
        EvalStartup startup = startup(database);

        startup.afterStart();
        assertThat(database.open()).isTrue();
        assertThat(database.<Integer>query(jdbc -> jdbc.sql("select count(*) from eval_item").query(Integer.class).single())).isZero();

        clearInvocations(background);
        startup.connectInBackground();
        verifyNoInteractions(background);
        database.destroy();
    }


    @Test
    @DisplayName("배포한 문항을 반영하지 못하면 평가를 받지 않고, 다음 간격에 다시 반영한 뒤에 받는다")
    void opensOnlyAfterDefinitionsApplied() {
        runInline();
        EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());
        EvalStartup startup = startup(database);
        doThrow(new IllegalStateException("changed")).doNothing().when(definitions).apply();

        startup.connectInBackground();
        assertThat(database.open()).isFalse();

        startup.connectInBackground();
        assertThat(database.open()).isTrue();
        database.destroy();
    }


    private EvalStartup startup(EvalDatabase database) {
        return new EvalStartup(database, definitions, deployCheckCleaner, mock(DeployCheckRuns.class), mock(EvalRuns.class), mock(QualityModelCalls.class),
            mock(EvalCleaner.class), mock(LegacyEvalConversations.class), live, background);
    }


    private void runInline() {
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(background).start(anyString(), any());
    }
}
