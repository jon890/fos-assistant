package com.bifos.assistant.mcp.tool.account.application.dto;

/** 저장한 계좌의 카드 종류다. 카드의 봉인한 본문에 이름으로 남으므로 이름을 바꾸지 않는다. */
public enum AccountCardKind {
    /** 번호를 사람이 넣는다. 새 계좌이거나 있는 계좌의 새 번호다. */
    ENTER_NUMBER,
    /** 있는 계좌의 번호를 사용자가 적은 새 번호로 바꾼다. */
    CHANGE_NUMBER,
    /** 말만 한 번호를 저장할지 묻는다. 숨긴 채 만들고 부탁한 일이 끝난 뒤 보인다. */
    ASK_SAVE,
    DELETE,
    /** 저장한 번호를 다시 보인다. */
    SHOW,
    /** 저장하거나 이름표를 고친 뒤 남기는 줄이다. 답을 기다리지 않는다. */
    SAVED;


    /** 답을 기다리는 동안 새 번호를 봉인해 두는가. */
    public boolean keepsNumber() {
        return this == CHANGE_NUMBER || this == ASK_SAVE;
    }
}
