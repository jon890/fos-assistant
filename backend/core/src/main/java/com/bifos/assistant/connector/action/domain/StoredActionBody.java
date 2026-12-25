package com.bifos.assistant.connector.action.domain;

import java.util.Objects;

/**
 * 승인 줄이 저장한 JSON 본문의 원문이다. 암호화를 쓰면 암호문이고 쓰지 않으면 받은 글 그대로다. 푸는 일은 {@link ConnectorActionBodyOpener} 와 금융
 * 스냅숏이 한다.
 *
 * <p>JSON 으로 읽지 않는다. 승인한 내용과 실행할 내용이 같은지를 이 글의 해시로 대조하므로 빈칸이나 칸 순서가 한 글자만 바뀌어도 실행이 거절된다. 암호문은
 * JSON 이 아니기도 하다. 글자로 내면 원문이 로그에 남을 수 있어 {@code toString} 은 내용을 가린다.
 *
 * @param text 저장한 글자 그대로
 */
public record StoredActionBody(String text) {

    public StoredActionBody {
        Objects.requireNonNull(text, "text");
    }


    static StoredActionBody of(String text) {
        return text == null ? null : new StoredActionBody(text);
    }


    @Override
    public String toString() {
        return "StoredActionBody[가림]";
    }
}
