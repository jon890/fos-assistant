package com.bifos.assistant.orchestration.subtask.application.port;

import java.util.Collection;

/** 맡은 일이 구매 단추를 확인하지 못해 누르지 않은 채 끝났는지 묻는 port 다. 단추를 막은 기록은 도구가 갖고, 도구는 하위 작업보다 위층이라 도구가 구현한다. */
public interface BlockedPurchases {

    /** 그 하위 작업에서 구매 단추를 막았고 그 뒤 누르지 못했는가. 기록이 없으면 거짓이다. */
    boolean leftBy(Long subtaskId);


    /** 사용자가 고쳐 달라고 해 새 지시로 처음부터 다시 하는 하위 작업이다. 앞 지시에서 막은 기록을 지운다. */
    void restarted(Collection<Long> subtaskIds);
}
