package com.bifos.assistant.hermes.infra;

import lombok.NonNull;

/** {@code PUT /api/env} 의 본문이다. */
record ProfileEnvBody(@NonNull String profile, @NonNull String key, @NonNull String value) {

    /** 환경 값을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "ProfileEnvBody[profile=" + profile + ", key=" + key + "]";
    }
}
