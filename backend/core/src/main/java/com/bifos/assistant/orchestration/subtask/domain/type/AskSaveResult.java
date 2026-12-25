package com.bifos.assistant.orchestration.subtask.domain.type;

/** 카드에서 저장을 고른 답의 결과다. 답과 함께 암호화해 두고, 이어 갈 글이 그 말을 그대로 옮긴다. */
public enum AskSaveResult {
    SAVED("카드에 보인 그대로 기억에 저장했다. 다시 저장하지 않는다. 결과 글에 저장한 것을 알린다."),
    UPDATED("기존 기억을 카드에 보인 그대로 고쳤다. 다시 저장하지 않는다. 결과 글에 고친 것을 알린다."),
    ALREADY_KNOWN("이미 같은 내용을 기억하고 있어 새로 남기지 않았다. 결과 글에 이미 기억하고 있다고 알린다."),
    /** 비서가 대화 글을 답으로 넘겼다. 사용자가 카드의 저장 내용을 보고 고른 것이 아니다. */
    NOT_ON_CARD("카드에서 직접 고른 답이 아니라 저장하지 않았다. 저장하지 않았다고 결과 글에 적는다."),
    /** 카드를 올릴 때 본 기억과 고를 때의 기억이 다르다. 사용자가 보지 못한 내용을 덮지 않는다. */
    CHANGED("카드를 올린 뒤 같은 제목의 기억이 바뀌어 덮지 않고 저장하지 않았다. 저장하지 않았다고 결과 글에 적는다."),
    SECRET_REFUSED("비밀값이라 저장하지 않았다. 저장하지 않았다고 결과 글에 적는다."),
    NOT_SAVED("지금은 저장할 수 없어 저장하지 않았다. 저장하지 않았다고 결과 글에 적는다.");


    private final String told;


    AskSaveResult(String told) {
        this.told = told;
    }


    public String told() {
        return told;
    }
}
