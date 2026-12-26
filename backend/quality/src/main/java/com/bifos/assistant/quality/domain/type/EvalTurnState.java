package com.bifos.assistant.quality.domain.type;

/** 평가 문항의 차례 하나가 어떻게 되었는지다. */
public enum EvalTurnState {
    RUNNING,
    DONE,
    /** 문항이 통과하지 못하고 멈춘 차례다. 한 문항에 하나뿐이다. */
    STOPPED
}
