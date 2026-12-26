package com.bifos.assistant.instruction.domain;

import java.util.List;

/** 지시문 한 벌이 온전하지 않다. 메시지에는 지시문의 열쇠와 문장, 자리, 이름만 적고 본문은 적지 않는다. */
public class IncompleteInstructionsException extends RuntimeException {

    private static final long serialVersionUID = 1L;


    public IncompleteInstructionsException(List<String> problems) {
        super("지시문이 온전하지 않다: " + String.join(", ", problems));
    }
}
