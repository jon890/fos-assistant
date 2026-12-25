package com.bifos.assistant.memory.domain.type;

/** 저장이 가리킨 줄(고칠 번호나 같은 글의 줄)에 지금 쓸 수 있는가다. 판정은 {@code MemorySaveTargets} 가 갖는다. */
public enum MemorySaveFit {
    /** 요청자가 쓰는 중인 줄이고 부른 도구가 다루는 종류다. */
    WRITABLE,
    /** 기억과 문서 가운데 부른 도구가 다루지 않는 종류다. 다른 저장 도구로 고친다. */
    OTHER_TOOL,
    /** 보관한 줄이다. */
    ARCHIVED,
    /** 다른 줄이 대신해 쓰이지 않는다. */
    SUPERSEDED,
    /** 남의 줄, 작업 지식, 승인 전, 풀지 못하는 줄, 그 실행이 받지 않는 영역의 줄이다. 있다는 사실을 알리지 않는다. */
    HIDDEN
}
