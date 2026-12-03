package com.bifos.assistant.connector.handoff.application.dto;

import java.util.regex.Pattern;

/** 승인 카드 단추 누르기 요청의 본문이다. {@code action} 은 카드 응답이 준 단추 번호다. */
public record LoginActionRequest(String action) {

    private static final Pattern ID = Pattern.compile("[0-9a-f]{8,64}");


    /** 정해진 모양의 번호인가. */
    public boolean valid() {
        return action != null && ID.matcher(action).matches();
    }
}
