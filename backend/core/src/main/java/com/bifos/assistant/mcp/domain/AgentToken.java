package com.bifos.assistant.mcp.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Hermes profile 이 Control Plane MCP 를 부를 때 쓰는 장기 토큰이다.
 *
 * <p>토큰은 profile 만 증명하고 사용자를 갖지 않는다(ADR-032). 원문은 발급 응답에서 한 번만 내고 해시만 저장한다.
 */
@Entity
@Table(name = "agent_token")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class AgentToken extends CreatedAtEntity {
    /** profile 만들기의 결과를 모르거나 만들다 만 profile 을 지우지 못한 채 폐기한 토큰의 이름표다. 그 이름의 다음 만들기가 이것을 보고 남은 profile 을 거둔다. */
    public static final String UNCONFIRMED_CREATE_LABEL = "unconfirmed profile create";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    /**
     * 한 번 묶으면 바꾸지 않는다. 다른 profile 에 쓰려면 새로 발급한다. 바꿔 끼우는 동안 옛 토큰과 새 토큰이 함께 쓰여 유일 제약을 두지 않는다. 비어 있는 줄은 profile 을 묶기
     * 전에 폐기된 옛 토큰뿐이다.
     */
    @Column(name = "profile_name", length = 64)
    @Getter
    private String profileName;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    @Getter
    private String tokenHash;

    @Column(nullable = false, length = 100)
    @Getter
    private String label;

    @Column(name = "last_used_at")
    @Getter
    private Instant lastUsedAt;

    @Column(name = "revoked_at")
    @Getter
    private Instant revokedAt;


    private AgentToken(String profileName, String tokenHash, String label) {
        this.profileName = profileName;
        this.tokenHash = tokenHash;
        this.label = label;
    }


    /** profile 에 묶인 새 토큰을 만든다. 사용자로 발급하는 길은 없다. */
    public static AgentToken issueFor(String profileName, String tokenHash, String label) {
        return new AgentToken(profileName, tokenHash, label);
    }


    public void markUsed(Instant now) {
        lastUsedAt = now;
    }


    /** 이 토큰으로 부른 profile 만들기의 결과를 모른다고 적는다. */
    public void markCreateUnconfirmed() {
        label = UNCONFIRMED_CREATE_LABEL;
    }


    /** 결과를 모르던 만들기를 거둬 더 볼 것이 없다고 적는다. */
    public void settleUnconfirmedCreate() {
        label = "profile " + profileName;
    }


    public void revoke(Instant now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }
}
