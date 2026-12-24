package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.SoulDocument;

/**
 * Hermes 대시보드의 profile 관리 API 를 부른다.
 *
 * <p>인터페이스로 둔 것은 실제 Hermes 없이 Control Plane 을 검사하기 위해서다. 무엇을 부르는지는
 * {@code hermes/docs/contract/profile-provisioning.md} 의 「profile 을 HTTP 로 만드는 길」이 갖는다.
 *
 * <p>여기서 profile 을 만드는 것까지만 한다. 만드는 순서와 실패했을 때 되돌리는 일은 {@code
 * HermesProfileProvisioner} 가 안다.
 */
public interface HermesDashboardClient {

    /** 그 이름의 profile 이 지금 있는지 본다. 읽지 못하면 오류로 끝난다. */
    boolean profileExists(String name);


    /**
     * profile 을 만든다.
     *
     * <p>본뜰 profile 을 주지 않는다. 주면 본뜬 profile 의 {@code API_SERVER_KEY} 까지 복사되어 key
     * 하나로 두 profile 이 열린다.
     *
     * <p>번들 스킬도 심지 않는다. 그 profile 이 쓰는 스킬은 따로 붙인다.
     *
     * <p>MCP 토큰을 같은 요청에 보낸다. 대시보드 plugin 이 설정 틀의 MCP 등록보다 먼저 {@code .env} 에 넣어, 만들기 직후 gateway 가
     * MCP 에 붙을 때 토큰이 있다. 뒤에 {@code PUT /api/env} 로 넣으면 첫 연결이 토큰 없이 실패하고 Hermes 가 다시 붙기를 미뤄, 그
     * 사이 첫 대화가 Control Plane 도구 없이 돈다({@code hermes/docs/contract/profile-provisioning.md} 의 「MCP 토큰은 틀보다
     * 먼저 넣는다」).
     *
     * <p>응답을 받지 못하고 끝나도 Hermes 는 만들기를 마저 끝낼 수 있다. 그래서 만들지 않은 것이 분명한 거절만 따로 알린다.
     *
     * @param mcpToken 그 profile 에 묶어 발급한 MCP 토큰 원문
     * @throws HermesRequestRejected Hermes 가 거절해 만들지 않았을 때. 이름이 이미 쓰이면 코드가 {@code HERMES_PROFILE_EXISTS} 다
     * @throws com.bifos.assistant.shared.error.ApiException 시간 초과, 연결 끊김, 5xx 처럼 만들었는지 모를 때
     */
    void createProfile(String name, String mcpToken);


    /** 그 profile 의 {@code .env} 에 값 하나를 쓴다. */
    void putEnv(String profile, String key, String value);


    /**
     * profile 을 지운다.
     *
     * <p>만들다 실패해 되돌릴 때와 Control Plane 이 만든 profile 을 거둘 때 부른다. 대시보드에서 이 경로는
     * 그 이름마다 따로 열어야 해서, 여는 일은 Hermes 쪽 plugin 이 맡는다.
     *
     * <p>대시보드 plugin 은 만들기와 지우기를 한 번에 하나씩 처리한다. 만들고 있는 profile 을 지우라고 부르면 만들기가 끝난 뒤에 지운다.
     *
     * <p>없는 profile 은 이미 지운 것으로 보고 정상 반환한다. 지우다 실패한 뒤 다시 지울 때 끝까지 가게
     * 하기 위해서다.
     */
    void deleteProfile(String name);


    /**
     * 그 profile 의 {@code SOUL.md} 를 읽는다.
     *
     * <p>파일이 없으면 본문이 빈 문자열이고 {@code exists} 가 거짓이다. 읽지 못한 것과 파일이 없는
     * 것은 다르다. 읽지 못하면 오류로 끝난다.
     */
    SoulDocument readSoul(String profileName);


    /**
     * 그 profile 의 {@code SOUL.md} 를 받은 본문으로 통째로 바꾼다.
     *
     * <p>일부를 고치는 것이 아니다. 무엇을 쓸지 정하는 일은 {@code PersonaService} 가 안다.
     */
    void putSoul(String profileName, String content);
}
