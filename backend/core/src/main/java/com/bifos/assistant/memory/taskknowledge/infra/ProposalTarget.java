package com.bifos.assistant.memory.taskknowledge.infra;

import com.bifos.assistant.memory.domain.TaskProposal;

/** 제안 줄의 번호와 대상이다. */
public interface ProposalTarget {
    Long getId();


    TaskProposal getTaskProposal();
}
