package com.bifos.assistant.usage.execution.application.dto;

/** 보냈지만 결과를 받지 못한 실행을 어떻게 정리할지다. */
public enum UnfinishedRun {
    /** 멈추라고 보내고, Hermes 에서 끝날 때까지 사용자 실행 자리를 쥔다(ADR-069). */
    HOLD_SLOT,
    /** 멈추라고만 보내고 사용자 실행 자리는 바로 돌려준다. */
    STOP
}
