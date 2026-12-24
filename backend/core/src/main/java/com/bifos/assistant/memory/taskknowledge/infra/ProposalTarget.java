package com.bifos.assistant.memory.taskknowledge.infra;

import com.bifos.assistant.memory.domain.TaskProposal;

/** 열린 제안의 번호와 대상이다. */
public interface OpenProposal {
    Long getId();


    TaskProposal getTaskProposal();
}
