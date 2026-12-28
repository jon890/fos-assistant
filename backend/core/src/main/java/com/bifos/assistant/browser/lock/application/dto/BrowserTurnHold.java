package com.bifos.assistant.browser.lock.application.dto;

/**
 * 이어 갈 실행을 보내는 쪽이 붙잡은 브라우저 차례 자리의 표다. 붙잡을 때마다 새로 받고, 놓을 때는 자기 표만 지운다.
 *
 * @param key 붙잡은 일의 차례 열쇠
 * @param id 그 사용자의 줄에서 겹치지 않는 번호
 * @param kind 언제 저절로 풀리는가
 */
public record BrowserTurnHold(String key, long id, Kind kind) {

    /** 붙잡은 까닭이다. 까닭마다 저절로 풀리는 때가 다르다. */
    public enum Kind {
        /** 이어 갈 실행을 보내는 중이다. 붙잡힌 일이 끝난 뒤 {@code resume-hold} 가 지나면 풀린다. */
        RESUMING,
        /** 놓아 줄 쪽이 따로 없다. 그 열쇠가 브라우저를 다시 받거나 {@code resume-hold} 가 지나면 풀린다. */
        UNTIL_USED,
        /** 같은 대화의 도는 답이 끝나기를 기다린다. 답이 길 수 있어 시간으로 풀지 않고, 붙잡은 쪽이 답이 끝날 때 놓는다. */
        DEFERRED
    }


    public boolean untilUsed() {
        return kind == Kind.UNTIL_USED;
    }


    public boolean deferred() {
        return kind == Kind.DEFERRED;
    }
}
