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
    /** 아침 브리핑이 기본 대화에서 열었다. */
    BRIEFING,
    /** 배포 때 있던 사용자마다 한 번, 개인 지식 문서를 남기려고 처음 채우기 작업이 열었다. */
    KNOWLEDGE_SEED,
    /** 하루 한 번 사용자의 개인 기억 영역들을 정리하려고 하루 정리 실행기가 열었다(ADR-20261204 / memory-job-runs). */
    MEMORY_ORGANIZE,
    /** 할 일 화면 추천 탭의 비서 제안을 하루 한 번 만들려고 04:00 작업이나 탭의 준비 요청이 열었다(ADR-20261208 / task-suggestions). */
    TASK_SUGGEST,
    /**
     * 사용자의 기억을 프로필 칸별 조각으로 나누려고 처음 나누기 실행기가 열었다. 낡은 가림을 다시 나눌 때도 같은 계기다. 도구를 하나도 받지 않는다
     * (docs/features/memory/user-profile/design.md 의 「처음 나누기(PR2)」, 설계 DECISION9).
     */
    PROFILE_SEED,
    /** 사용자가 부탁한 조건을 예약 작업이 되풀이해 확인하려고 열었다(docs/features/proactive/condition-watch/design.md). */
    WATCH;


    /**
     * 사람이 단추를 누르거나 매일 깨우기가 연 계기다. 같은 사용자와 에이전트의 지난 살펴보기, 기억 경계, 열지 않은 보고를 이 계기로만 읽는다. 사건
     * 실행은 새 항목만 보고, 아침 브리핑은 기본 비서의 번호로 돌아 같은 에이전트의 줄에 섞이므로 뺀다.
     */
    public static final Set<CheckTrigger> WAKE_TRIGGERS = Set.of(MANUAL, SCHEDULED);

    /** 사용자에게 알린 보고를 남기는 점검 자리의 계기다. 이미 알린 발견을 읽을 때 사건 실행의 보고도 넣는다. */
    public static final Set<CheckTrigger> SPOT_TRIGGERS = Set.of(MANUAL, SCHEDULED, EVENT);

    /**
     * 기억 작업 계기다. 사람이 보지 않고 답과 보고와 실패 알림 줄을 남기지 않는다. 프로필 처음 나누기만 격리한다. 지난 살펴보기 조회와
     * 쓰기 허용 계산에서 이 묶음을 본다.
     */
    public static final Set<CheckTrigger> MEMORY_JOBS = Set.of(KNOWLEDGE_SEED, MEMORY_ORGANIZE, PROFILE_SEED);

    /** 사람이 보는 살펴보기가 아니라 다른 기능이 쓰는 실행이다. 상태 조회와 다음 깨우기가 읽는 「마지막 살펴보기」 에서 뺀다. */
    public static final Set<CheckTrigger> BACKGROUND_JOBS = Set.of(KNOWLEDGE_SEED, MEMORY_ORGANIZE, TASK_SUGGEST, PROFILE_SEED, WATCH);

    /** 도는 살펴보기 판정이 세지 않는 계기다. 아침 브리핑은 기본 대화에서 돌고, 비서 제안끼리는 그날 줄 판정이 하나로 묶는다. 지켜보기는 회차마다 예약 작업이 연다. */
    public static final Set<CheckTrigger> UNCOUNTED_RUNNING = Set.of(BRIEFING, TASK_SUGGEST, WATCH);


    /** 기억 작업 계기인가. */
    public boolean memoryJob() {
        return MEMORY_JOBS.contains(this);
    }


    /** 답, 보고, 무소식 줄, 실패 알림 줄을 남기지 않는 실행인가. 기억 작업, 비서 제안, 지켜보기다. 지켜보기가 알릴 것은 예약 작업이 회차를 닫을 때 남긴다. */
    public boolean quiet() {
        return memoryJob() || this == TASK_SUGGEST || this == WATCH;
    }


    /** 시작할 때 고른 맡길 곳으로만 다른 에이전트에 맡기는 계기인가. 아침 브리핑과 비서 제안이다. 맡길 곳 구역, 맡기기 판정, 자식 중지가 이 판정을 따른다. */
    public boolean choosesDelegates() {
        return this == BRIEFING || this == TASK_SUGGEST;
    }


    /**
     * 실행 입력에 "작업 폴더" 단락을 받는 계기인가. 하루 정리, 프로필 처음 나누기, 비서 제안, 지켜보기는 작업 폴더 안내를 넣지 않는다
     * (docs/features/agent/file-space-read/design.md 의 「"작업 폴더" 단락」).
     */
    public boolean readsWorkFolder() {
        return this != MEMORY_ORGANIZE && this != PROFILE_SEED && this != TASK_SUGGEST && this != WATCH;
    }


    /** 사용자가 시키지 않았는데 결과를 먼저 알리는 살펴보기인가. 하루에 알리는 횟수와 조용한 시간, 대화 중 미루기를 이 계기에만 건다. */
    public boolean speaksFirst() {
        return this == SCHEDULED || this == EVENT;
    }


    /**
     * 하루 한도를 다 써 돌지 못했을 때 건너뛴 까닭을 살펴보기 줄로 남기는 계기인가. 예약 작업의 발화가 까닭을 남기는 브리핑과 지켜보기, 확인 결과에 남기는 사건 감지, 시도로도
     * 세지 않는 처음 채우기와 처음 나누기는 줄을 남기지 않는다(docs/features/admin/usage-daily-quota/design.md 의 "한도 판정").
     */
    public boolean recordsQuotaSkip() {
        return this == SCHEDULED || this == MEMORY_ORGANIZE || this == TASK_SUGGEST;
    }


    /** 사람이 지켜보지 않는 실행인가. 사용자 대화 한 자리를 남겨 두는 백그라운드 자리를 쓴다. */
    public boolean unattended() {
        return this != MANUAL;
    }


    /**
     * 바깥 서비스를 보기만 하는 실행인가(ADR-20261203 / unattended-tools 의 2026-12-23 개정). 사용자가 단추를 눌러 바로 보는 실행과 도구를 받지 않는 프로필 처음
     * 나누기는 그 기준을 받지 않는다.
     */
    public boolean viewOnly() {
        return unattended() && this != PROFILE_SEED;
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
