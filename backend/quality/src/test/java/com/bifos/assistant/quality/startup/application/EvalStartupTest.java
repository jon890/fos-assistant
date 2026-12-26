package com.bifos.assistant.quality.startup.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 기동과 따로 평가 DB 에 붙는 것을 본다. */
class EvalStartupTest {

    private final BackgroundTasks background = mock(BackgroundTasks.class);


    @Test
    @DisplayName("평가 DB 주소가 없으면 기동 때도 간격마다도 접속을 시작하지 않는다")
    void doesNothingWithoutUrl() {
        EvalDatabase database = EvalTestDatabase.at("");
        EvalStartup startup = new EvalStartup(database, background);

        startup.afterStart();
        startup.connectInBackground();

        verifyNoInteractions(background);
        assertThat(database.open()).isFalse();
    }


    @Test
    @DisplayName("평가 DB 에 닿지 못해도 기동은 오류 없이 끝나고 닫힌 채 다음 간격을 기다린다")
    void survivesUnreachable() {
        runInline();
        EvalDatabase database = EvalTestDatabase.at("jdbc:h2:tcp://127.0.0.1:1/none");

        assertThatCode(new EvalStartup(database, background)::afterStart).doesNotThrowAnyException();

        assertThat(database.open()).isFalse();
        database.destroy();
    }


    @Test
    @DisplayName("닿으면 표를 만들고 열며, 연 뒤에는 간격이 와도 다시 접속하지 않는다")
    void connectsOnce() {
        runInline();
        EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());
        EvalStartup startup = new EvalStartup(database, background);

        startup.afterStart();
        assertThat(database.open()).isTrue();
        assertThat(database.<Integer>query(jdbc -> jdbc.sql("select count(*) from eval_item").query(Integer.class).single())).isZero();

        clearInvocations(background);
        startup.connectInBackground();
        verifyNoInteractions(background);
        database.destroy();
    }


    private void runInline() {
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(background).start(anyString(), any());
    }
}
