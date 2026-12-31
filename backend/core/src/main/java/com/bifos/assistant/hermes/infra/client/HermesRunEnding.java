package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.runtime.application.dto.SessionRuntime;

/**
 * 끝난 실행의 상태와 결과 값이다.
 *
 * @param pendingSteerKnown 넘어간 steer 글이 있었는지 아는가. 끝 사건을 얻지 못했거나 정상 종료로 끊긴 실행이면 거짓이다
 */
record HermesRunEnding(
    String status,
    String error,
    String pendingSteer,
    boolean pendingSteerKnown,
    SessionRuntime runtime) {

    HermesRunEnding(String status, String error, String pendingSteer, boolean pendingSteerKnown, String model, String provider) {
        this(status, error, pendingSteer, pendingSteerKnown, new SessionRuntime(model, provider));
    }


    HermesRunEnding {
        if (runtime != null && runtime.model() == null && runtime.provider() == null) {
            runtime = null;
        }
    }
}
