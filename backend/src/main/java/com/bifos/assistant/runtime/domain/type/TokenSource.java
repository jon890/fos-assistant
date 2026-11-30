package com.bifos.assistant.runtime.domain.type;

/**
 * 실행 기록의 토큰 수를 어디서 얻었는지다(docs/features/runtime-abstraction/design.md 의 「port 규약」).
 *
 * <p>비교 표가 런타임별 토큰을 모을 때 빈 칸이 「런타임이 주지 않았다」 인지 「읽다가 실패했다」 인지 나누려고 둔다.
 */
public enum TokenSource {
    /** 런타임이 정확한 값을 알려 주었다. 응답에 넣었거나 런타임 구현이 런타임의 기록에서 읽었다. */
    REPORTED,

    /** 런타임이 토큰을 알려 주지 않는다. 토큰 칸은 비어 있다. */
    UNAVAILABLE,

    /** 런타임의 기록에서 읽어야 하는데 읽지 못했다. 파일이 없거나 모양이 달랐다. 토큰 칸은 비어 있다. */
    READ_FAILED
}
