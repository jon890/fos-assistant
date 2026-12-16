package com.bifos.assistant.hermes.application.port;

import java.util.Optional;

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
     * @param mcpToken 그 profile 에 묶어 발급한 MCP 토큰 원문
     */
    void createProfile(String name, String mcpToken);


    /**
     * 답 중 글 판정 전용 profile 을 만든다. 대시보드 plugin 이 에이전트 틀 대신 판정 틀(도구, 기억, MCP 없음)을 쓰고, 같은 요청 안에서 도구가
     * 비었는지 확인한다(mid-turn-message 설계 「판정 profile」). 확인이 실패하면 plugin 이 지우고 오류로 끝난다.
     */
    void createJudgeProfile(String name);


    /**
     * 그 profile 이 판정 profile 조건(도구, 기억, MCP, 대체 provider 없음)을 지키는지다.
     *
     * @return 없는 profile 이면 빈 값
     */
    Optional<Boolean> judgeReadiness(String name);


    /** 그 profile 의 {@code .env} 에 값 하나를 쓴다. */
    void putEnv(String profile, String key, String value);


    /**
     * profile 을 지운다.
     *
     * <p>만들다 실패해 되돌릴 때와 Control Plane 이 만든 profile 을 거둘 때 부른다. 대시보드에서 이 경로는
     * 그 이름마다 따로 열어야 해서, 여는 일은 Hermes 쪽 plugin 이 맡는다.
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
