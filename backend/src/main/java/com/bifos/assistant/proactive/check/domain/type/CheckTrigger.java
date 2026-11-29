package com.bifos.assistant.proactive.check.domain.type;

/** 살펴보기를 연 계기다. */
public enum CheckTrigger {
    /** 사용자가 단추를 눌러 열었다. */
    MANUAL,
    /** 매일 깨우기가 열었다. */
    SCHEDULED,
    /** 사건 감지가 새 항목을 보고 열었다(ADR-20261105 / event-watch). */
    EVENT,
    /** 아침 브리핑이 기본 대화에서 열었다(ADR-20261130 / morning-briefing). */
    BRIEFING;


    /** 사람이 지켜보지 않는 실행인가. 사용자 대화 한 자리를 남겨 두는 백그라운드 자리를 쓴다. */
    public boolean unattended() {
        return this != MANUAL;
    }


    /** 알릴 것이 없으면 대화와 보고를 남기지 않는 실행인가. 사람이 부르지 않은 실행이 모두 그렇다. */
    public boolean silentWhenEmpty() {
        return unattended();
    }


    /** 살펴보기의 시간, 도구 호출, 맡기기 상한을 받는가. 아침 브리핑만 받지 않는다(사용자 결정 2026-11-30). */
    public boolean limited() {
        return this != BRIEFING;
    }


    /** 안전 목록 밖의 도구를 fos-ctx 의 도구 판정으로 막는 트리인가. 사건 실행과 아침 브리핑이다. */
    public boolean toolGuarded() {
        return this == EVENT || this == BRIEFING;
    }
}
