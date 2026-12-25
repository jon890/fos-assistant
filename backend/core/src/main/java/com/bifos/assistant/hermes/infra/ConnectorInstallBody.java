package com.bifos.assistant.hermes.infra;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.NonNull;

/** {@code PUT /api/connectors} 의 본문이다. 붙이기면 {@code bind} 가 있고 떼기면 없다. */
record ConnectorInstallBody(
    @NonNull String profile,
    @NonNull String plugin,
    boolean enabled,
    @JsonInclude(JsonInclude.Include.NON_NULL) ConnectorBindBody bind,
    @NonNull @JsonProperty("sandbox_owner") String sandboxOwner) {

    static ConnectorInstallBody attach(String profile, String plugin, @NonNull ConnectorBindBody bind, String sandboxOwner) {
        return new ConnectorInstallBody(profile, plugin, true, bind, sandboxOwner);
    }


    static ConnectorInstallBody detach(String profile, String plugin, String sandboxOwner) {
        return new ConnectorInstallBody(profile, plugin, false, null, sandboxOwner);
    }
}
