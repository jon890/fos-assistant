package com.bifos.assistant.quality.question.domain;

import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * 묶음이나 문항의 글이 검사에 걸렸다. 기동과 CI 는 메시지를 로그에 남기고, 화면은 칸의 자리와 까닭을 보인다.
 */
@Getter
@Accessors(fluent = true)
public class InvalidDefinitionException extends IllegalStateException {

    /** 글 안에서 칸의 자리다. {@code turns[0].text} 처럼 적는다. 글 전체면 빈 글자다. */
    private final String field;
    private final String reason;


    /** @param name 묶음 파일 이름 */
    public InvalidDefinitionException(String name, String field, String reason) {
        super("invalid eval bundle " + name + ": " + reason);
        this.field = field;
        this.reason = reason;
    }


    /** 글을 우리 타입으로 읽지 못했다. */
    public InvalidDefinitionException(String name, String field, String reason, RuntimeException cause) {
        super("cannot read eval bundle " + name + ": " + cause.getMessage(), cause);
        this.field = field;
        this.reason = reason;
    }
}
