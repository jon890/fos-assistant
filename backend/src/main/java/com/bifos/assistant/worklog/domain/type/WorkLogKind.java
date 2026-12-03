package com.bifos.assistant.worklog.domain.type;

/** 작업 기록 줄의 종류다. 화면의 고르기 칸이 된다(스펙 open-agent-tools REQ14). */
public enum WorkLogKind {
    /** 플러그인 쓰기 */
    WRITE,
    /** 밖으로 보내기. 플러그인이 상시 허락을 줄 수 없다고 선언한 도구다(ADR-065) */
    SEND,
    /** "내 브라우저" 화면 조작의 쓰기 단계 */
    BROWSER,
    /** 실행 공간의 셸 명령과 파일 쓰기 */
    SHELL,
    /** 저장한 로그인과 플러그인 연결 값 꺼내기 */
    SECRET
}
