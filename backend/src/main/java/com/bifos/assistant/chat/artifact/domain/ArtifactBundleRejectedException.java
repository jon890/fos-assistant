package com.bifos.assistant.chat.artifact.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;

/** 걸린 주소는 응답에만 담고, 로그에 남는 예외 메시지에는 까닭만 넣는다. */
public class ArtifactBundleRejectedException extends ApiException {

    private final String reference;


    public ArtifactBundleRejectedException(String reason, String reference) {
        super(ErrorCode.ARTIFACT_VAULT_UNSUPPORTED, reason);
        this.reference = reference;
    }


    @Override
    public String responseReason() {
        return getMessage();
    }


    @Override
    public String responseReference() {
        return reference;
    }
}
