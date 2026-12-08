package com.bifos.assistant.memory.userprofile.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;

/**
 * 프로필 칸의 값이 검사를 지나지 못했다. 응답의 {@code reason} 은 {@code <칸 키>:<까닭>} 이고 화면이 그것으로 까닭을 보인다. 메시지에 값을 넣지 않는다.
 */
public class UserProfileRejectedException extends ApiException {

    private final String reason;


    public UserProfileRejectedException(UserProfileField field, String reason) {
        super(ErrorCode.VALIDATION_FAILED, "user profile " + field.key() + " is invalid: " + reason);
        this.reason = field.key() + ":" + reason;
    }


    @Override
    public String responseReason() {
        return reason;
    }
}
