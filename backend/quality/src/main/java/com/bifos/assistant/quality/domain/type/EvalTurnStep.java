package com.bifos.assistant.quality.domain.type;

/** 평가 문항의 차례가 마지막으로 하던 일이다. */
public enum EvalTurnStep {
    /** 보내기 전의 준비다. 첫 차례에는 문항 준비가 든다. */
    PREPARE,
    /** 차례에 적힌 화면 단추 동작이다. */
    ACTION,
    ANSWER,
    /** 맡긴 일과 그 결과 전달을 기다린다. */
    DELEGATED,
    /** 승인 카드나 질문 카드를 다룬다. */
    CARD,
    /** 모든 차례를 마치고 답을 판정한다. */
    JUDGE
}
