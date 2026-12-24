package com.bifos.assistant.chat.turn.application.port;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckTurnTest {

    /** 기본값만 쓰는 자동 turn 이다. 기본값이 아닌 동작은 쓰지 않는다. */
    private static final CheckTurn DEFAULTS = new CheckTurn() {
        @Override
        public String instructions() {
            return "";
        }


        @Override
        public String input() {
            return "";
        }


        @Override
        public String startNotice() {
            return "";
        }


        @Override
        public boolean evaluation() {
            return false;
        }


        @Override
        public boolean renewSession() {
            return false;
        }


        @Override
        public void started(Long executionId, String hermesRootSessionId) {
        }


        @Override
        public void toolStarted(Long executionId) {
        }


        @Override
        public CheckAnswer answer(Long executionId, String output) {
            return null;
        }


        @Override
        public String stoppedNotice() {
            return "";
        }


        @Override
        public boolean holdPendingOnStop() {
            return false;
        }
    };


    @Test
    @DisplayName("readsWorkFolder 를 고르지 않은 자동 turn 은 실행 입력에 작업 폴더 단락을 받는다")
    void readsWorkFolderByDefault() {
        assertThat(DEFAULTS.readsWorkFolder()).isTrue();
    }
}
