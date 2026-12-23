package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.runtime.domain.RuntimeTarget;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Getter;

/** turn 이 런타임에 제출한 실행 하나의 참조와 중지 전달 여부다. 중지 전달 여부는 turn 의 중지를 맡은 쪽만 고친다. */
@Getter
public final class TurnRunRef {
    private final RuntimeTarget target;
    private final String runId;
    private final AtomicBoolean stopSent = new AtomicBoolean();


    public TurnRunRef(RuntimeTarget target, String runId) {
        this.target = target;
        this.runId = runId;
    }
}
