package com.bifos.assistant.orchestration.subtask.application.port;

/** 맡은 일이 구매 단추를 확인하지 못해 누르지 않은 채 끝났는지 묻는 port 다. 단추를 막은 기록은 도구가 갖고, 도구는 하위 작업보다 위층이라 도구가 구현한다. */
public interface BlockedPurchases {

    /** 그 하위 작업에서 구매 단추를 막았고 그 뒤 누르지 못했는가. 기록이 없으면 거짓이다. */
    boolean leftBy(Long subtaskId);
}
