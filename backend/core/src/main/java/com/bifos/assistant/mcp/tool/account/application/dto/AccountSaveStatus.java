package com.bifos.assistant.mcp.tool.account.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 저장 도구와 카드 도구가 모델에게 주는 상태다. */
public enum AccountSaveStatus {
    SAVED,
    UPDATED,
    /** 같은 번호가 이미 있어 더하지 않았다. */
    ALREADY_SAVED,
    /** 전에 저장하지 않기로 한 번호라 묻지 않는다. */
    DECLINED_BEFORE,
    /** 사람이 답할 카드를 띄웠다. 저장한 계좌는 아직 그대로다. */
    CARD_OPENED,
    /** 저장할지 묻는 카드를 부탁한 일이 끝난 뒤 보인다. 아직 저장하지 않았다. */
    CARD_WAITING,
    /** 사용자가 쓴 글에서 번호를 하나로 정하지 못해 묻지 않는다. */
    NO_NUMBER,
    /** 사람이 직접 쓴 메시지로 시작한 실행이 아니다. */
    NOT_HUMAN_TURN,
    /** 이름표에 번호가 있거나 이름표의 모양이 틀렸다. */
    LABEL_REJECTED,
    NICKNAME_TAKEN,
    FULL,
    NOT_FOUND,
    UNAVAILABLE;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
