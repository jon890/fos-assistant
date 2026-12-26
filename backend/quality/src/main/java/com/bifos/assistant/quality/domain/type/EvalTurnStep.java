package com.bifos.assistant.quality.domain.type;

/** 평가 문항의 차례가 마지막으로 하던 일이다. */
public enum EvalTurnStep {
    /** 보내기 전의 준비다. 첫 차례에는 문항 준비가 든다. */
    PREPARE,
    /** 차례에 적힌 화면 단추 동작이다. */
    ACTION,
    /** 보내고 답을 기다린다. 맡긴 일의 결과를 전하는 답도 여기다. */
    ANSWER,
    /** 도는 답 없이 맡긴 일이 끝나기를 기다린다. */
    DELEGATED,
    /** 승인 카드나 질문 카드를 다룬다. */
    CARD,
    /** 모든 차례를 마치고 답을 판정한다. */
    JUDGE
}
