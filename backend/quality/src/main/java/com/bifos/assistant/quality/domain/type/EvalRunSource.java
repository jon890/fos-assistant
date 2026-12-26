package com.bifos.assistant.quality.domain.type;

/** 실행 결과가 온 곳이다. {@code eval_run.source} 에 이름이 저장된다. */
public enum EvalRunSource {
    /** 이 서버가 돌렸다. */
    OPERATIONS,
    /** 개발자가 로컬에서 돌려 올렸다. 고치는 중인 코드로 돈 결과라 운영의 합계와 섞지 않는다. */
    LOCAL
}
