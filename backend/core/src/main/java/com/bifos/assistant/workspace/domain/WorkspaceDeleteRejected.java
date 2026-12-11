package com.bifos.assistant.workspace.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;

/** 권한 도우미가 요청 형식을 거절했다. 같은 요청을 그대로 보내도 지울 수 없다. */
public class WorkspaceDeleteRejected extends ApiException {

    public WorkspaceDeleteRejected() {
        super(ErrorCode.WORKSPACE_DELETE_FAILED, "workspace delete helper failed");
    }
}
