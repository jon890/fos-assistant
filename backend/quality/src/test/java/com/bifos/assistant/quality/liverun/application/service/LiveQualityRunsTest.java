package com.bifos.assistant.quality.liverun.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 이 서버에서 도는 실행기를 세는지 본다. */
class LiveQualityRunsTest {

    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final LiveQualityRuns live = new LiveQualityRuns(background);


    @Test
    @DisplayName("띄운 때부터 도는 것으로 세고, 실행기가 예외로 끝나도 센 것을 뺀다")
    void countsUntilRunnerEnds() {
        live.start("eval-run-1", () -> {
            throw new IllegalStateException("멈춤");
        });
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(background).start(eq("eval-run-1"), task.capture());
        assertThat(live.any()).isTrue();

        assertThatThrownBy(task.getValue()::run).isInstanceOf(IllegalStateException.class);

        assertThat(live.any()).isFalse();
    }


    @Test
    @DisplayName("띄우지 못한 실행기는 세지 않는다")
    void doesNotCountFailedStart() {
        when(background.start(anyString(), any())).thenThrow(new IllegalStateException("띄우지 못했다"));

        assertThatThrownBy(() -> live.start("eval-run-1", () -> {
        })).isInstanceOf(IllegalStateException.class);

        assertThat(live.any()).isFalse();
    }
}
