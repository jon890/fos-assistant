package com.bifos.assistant.task.application.dto;

/** [이어 하기] 의 답이다(resume-yesterday 설계 「이어 하기 API(PR2)」). */
public enum ResumeOutcome {
    /** 살아 있는 카드가 있다. 화면이 그 카드로 간다. */
    LIVE,
    /** 같은 일을 다시 시켰다. 기본 대화의 대기 줄에 글이 들어갔다. */
    RESUMED,
    /** 이미 이어 가고 있다. */
    ALREADY_RUNNING,
    /** 그만둔 일이다. */
    STOPPED,
    /** 이미 끝난 일이다. */
    FINISHED,
    /** 지켜보기의 처음 부탁이 담긴 메시지가 지워졌거나 읽을 수 없어 시작하지 않았다. */
    REQUEST_GONE
}
