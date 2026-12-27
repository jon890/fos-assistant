package com.bifos.assistant.hermes.infra.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * {@code PUT /api/config} 의 본문이다. 도구 저장과 스킬 게시가 함께 쓴다.
 *
 * @param requireSandbox 참일 때만 싣는다. 이 칸을 모르는 옛 plugin 이 보통 저장까지 400 으로 거절하지 않게 한다
 * @param ensureImageService 참일 때만 싣는다. 까닭은 {@code requireSandbox} 와 같다
 */
record ProfileConfigBody(
    String profile,
    Config config,
    @JsonProperty("sandbox_owner") String sandboxOwner,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) @JsonProperty("require_sandbox") boolean requireSandbox,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) @JsonProperty("ensure_image_service") boolean ensureImageService) {

    static ProfileConfigBody toolsets(
        String profile, List<String> apiServer, String sandboxOwner, boolean requireSandbox, boolean ensureImageService) {
        return new ProfileConfigBody(
            profile, new Config(null, new PlatformToolsets(apiServer)), sandboxOwner, requireSandbox, ensureImageService);
    }


    /** @param apiServer 함께 쓸 도구 목록. 스킬 경로만 바꾸면 null 이고 칸을 싣지 않는다 */
    static ProfileConfigBody skills(
        String profile, List<String> externalDirs, List<String> apiServer, String sandboxOwner, boolean requireSandbox) {
        PlatformToolsets toolsets = apiServer == null ? null : new PlatformToolsets(List.copyOf(apiServer));
        return new ProfileConfigBody(
            profile, new Config(new Skills(List.copyOf(externalDirs)), toolsets), sandboxOwner, requireSandbox, false);
    }


    private record Config(
        @JsonInclude(JsonInclude.Include.NON_NULL) Skills skills,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("platform_toolsets") PlatformToolsets platformToolsets) {
    }

    private record Skills(@JsonProperty("external_dirs") List<String> externalDirs) {
    }

    private record PlatformToolsets(@JsonProperty("api_server") List<String> apiServer) {
    }
}
