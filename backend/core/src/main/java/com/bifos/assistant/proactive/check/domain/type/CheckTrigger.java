package com.bifos.assistant.proactive.check.domain.type;

import java.util.Set;

/** 살펴보기를 연 계기다. */
public enum CheckTrigger {
    /** 사용자가 단추를 눌러 열었다. */
    MANUAL,
    /** 매일 깨우기가 열었다. */
    SCHEDULED,
    /** 사건 감지가 새 항목을 보고 열었다(ADR-20261105 / event-watch). */
    EVENT,
    /** 아침 브리핑이 기본 대화에서 열었다(ADR-20261130 / morning-briefing). */
    BRIEFING,
    /** 배포 때 있던 사용자마다 한 번, 개인 지식 문서 초안을 제안하려고 처음 채우기 작업이 열었다(ADR-20261203 / personal-knowledge). */
    KNOWLEDGE_SEED,
    /** 하루 한 번 사용자의 개인 기억 collection 하나를 정리하려고 하루 정리 실행기가 열었다(ADR-20261204 / memory-job-runs). */
    MEMORY_ORGANIZE;


    /**
     * 사람이 단추를 누르거나 매일 깨우기가 연 계기다. 같은 사용자와 에이전트의 지난 살펴보기, 기억 경계, 열지 않은 보고를 이 계기로만 읽는다. 사건
     * 실행은 새 항목만 보고, 아침 브리핑은 기본 비서의 번호로 돌아 같은 에이전트의 줄에 섞이므로 뺀다.
     */
    public static final Set<CheckTrigger> WAKE_TRIGGERS = Set.of(MANUAL, SCHEDULED);

    /** 사용자에게 알린 보고를 남기는 점검 자리의 계기다. 이미 알린 발견을 읽을 때 사건 실행의 보고도 넣는다. */
    public static final Set<CheckTrigger> SPOT_TRIGGERS = Set.of(MANUAL, SCHEDULED, EVENT);

    /**
     * 기억 작업 계기다. 사람이 보지 않고, 기억 도구만 받으며, 답과 보고와 실패 알림 줄을 남기지 않는다. 지난 살펴보기 조회와 쓰기 허용 계산, 도구 판정이 이
     * 묶음으로 본다.
     */
    public static final Set<CheckTrigger> MEMORY_JOBS = Set.of(KNOWLEDGE_SEED, MEMORY_ORGANIZE);


    /** 기억 작업 계기인가. */
    public boolean memoryJob() {
        return MEMORY_JOBS.contains(this);
    }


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

}
