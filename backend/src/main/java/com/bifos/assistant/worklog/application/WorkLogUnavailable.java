package com.bifos.assistant.worklog.application;

/** 작업 기록을 쓰지 못했다. 부르는 쪽은 그 동작을 하지 않는다(스펙 open-agent-tools DECISION30). 까닭은 메시지에만 두고 원문은 넣지 않는다. */
public class WorkLogUnavailable extends IllegalStateException {

    public WorkLogUnavailable(String reason) {
        super(reason);
    }
}
