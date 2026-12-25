package com.bifos.assistant.agent.application.port;

import com.bifos.assistant.agent.application.dto.IssuedProfileToken;

/**
 * profile 에 묶인 MCP 토큰을 발급하고 폐기한다. {@code agent} 보다 위인 {@code mcp} 가 구현한다.
 *
 * <p>모두 부르는 쪽 트랜잭션과 떼어 곧바로 커밋한다. 발급은 Hermes 가 붙는 순간 유효해야 하고, 폐기는 부르는 쪽이 되돌려져도 남아야 한다.
 */
public interface ProfileTokens {

    /** profile 에 묶인 새 토큰을 발급한다. */
    IssuedProfileToken issueForProfile(String profileName, String label);


    /** 방금 발급한 토큰 하나만 폐기한다. 이미 폐기했거나 없으면 아무것도 하지 않는다. */
    void revokeIssued(Long tokenId);


    /** 그 profile 에 묶인 폐기 안 된 토큰을 모두 폐기한다. */
    void revokeAllFor(String profileName);


    /** 방금 발급한 토큰을 폐기하고, 그 토큰으로 부른 만들기의 결과를 모른다고 적는다. */
    void revokeUnconfirmed(Long tokenId);


    /** 결과를 모르던 만들기를 거뒀다고 적는다. */
    void settleUnconfirmed(String profileName);


    /** 그 이름으로 만들다 결과를 모른 채 끝났고 아직 거두지 못한 것이 있는가. */
    boolean hasUnconfirmedCreate(String profileName);


    /** 그 profile 에 폐기하지 않은 토큰이 있는가. */
    boolean hasLiveToken(String profileName);
}
