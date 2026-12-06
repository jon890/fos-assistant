package com.bifos.assistant.chat.modelchoice.application.dto;

/** 범주의 종류다(Claude 구독 스펙 DECISION26). */
public enum ModelCategoryKind {
    /** 그룹이 함께 쓰는 계정으로 도는 범주. 하나뿐이고 그룹 기본 범주다. */
    SHARED,
    /** provider 선언마다 하나인 개인 구독 범주. 사용자 자기 토큰으로 돈다. */
    PERSONAL
}
