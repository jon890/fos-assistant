package com.bifos.assistant.memory.taskknowledge.application.dto;

/** 비서가 낸 제안의 처리 결과다. 저장돼 있던 제안의 글은 담지 않는다. 그 글은 읽기 도구로만 나간다. */
public enum ProposalSubmission {
    STORED,
    /** 저장했지만 낸 사람에게 돌려주지 않는다. 그 사람이 막혔던 글이거나, 관리자가 버린 적이 있거나, 읽은 뒤 공용 절이 바뀌었다. */
    STORED_NOT_RETURNED,
    /** 그 사이트에서 일하지 않았고 사용자에게 직접 들은 말로도 볼 수 없다. */
    NOT_ALLOWED,
    /** 평가 전용 사용자의 제안은 저장하지 않는다. */
    EVALUATION,
    /** 같은 글을 관리자가 이미 받아들였고, 이 실행이 지금 공용 절을 읽지 않았다. */
    ALREADY_ACCEPTED,
    /** 같은 절에 낸 내 옛 제안을 이 실행이 읽지 않았다. */
    READ_FIRST
}
