package com.bifos.assistant.connector.secret.application.dto;

/** 값 받기를 거절한 까닭과 HTTP 상태다. 낱말은 실행기의 실패 글에 들어간다. */
public enum CredentialRejection {
    TICKET(401, "ticket"),
    CONNECTION_MISMATCH(403, "connection_mismatch"),
    RUN_INACTIVE(409, "run_inactive"),
    NOT_READY(409, "not_ready"),
    RECONNECT_REQUIRED(409, "reconnect_required"),
    KEY_UNAVAILABLE(503, "key_unavailable");


    private final int status;
    private final String word;


    CredentialRejection(int status, String word) {
        this.status = status;
        this.word = word;
    }


    public int status() {
        return status;
    }


    public String word() {
        return word;
    }
}
