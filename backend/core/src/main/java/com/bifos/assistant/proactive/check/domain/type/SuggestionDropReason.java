package com.bifos.assistant.proactive.check.domain.type;

/** 비서 제안 카드를 검사에서 버린 까닭이다. 이름은 받은 결과의 로그 줄에 그대로 남는다. 카드 글은 담지 않는다. */
public enum SuggestionDropReason {
    /** 원소가 JSON 객체가 아니다. */
    NOT_OBJECT,
    /** 제목이 없거나 상한을 넘는다. */
    TITLE,
    /** 근거, 까닭, 할 일 가운데 빈 칸이 있다. */
    THREE_PARTS,
    /** 세 칸을 붙인 설명이 상한을 넘는다. */
    DESCRIPTION,
    /** 목표 글이 없거나 상한을 넘는다. */
    GOAL,
    /** 단계의 수나 글이 맞지 않는다. */
    STEPS,
    /** 근거가 없거나 정한 꼴이 아니다. */
    BASIS,
    /** 금액, 긴 숫자, 메일 주소, 전화번호 꼴이 들었다. */
    SENSITIVE,
    /** 앞 카드와 근거가 같다. */
    DUPLICATE_BASIS
}
