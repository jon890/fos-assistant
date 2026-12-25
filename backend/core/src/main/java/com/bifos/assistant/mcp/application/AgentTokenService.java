package com.bifos.assistant.mcp.application;

import com.bifos.assistant.agent.application.dto.IssuedProfileToken;
import com.bifos.assistant.agent.application.port.ProfileTokens;
import com.bifos.assistant.mcp.application.dto.AgentTokenView;
import com.bifos.assistant.mcp.application.dto.IssuedToken;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.hermes.application.dto.HermesProfileName;
import com.bifos.assistant.mcp.domain.AgentToken;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * MCP 토큰의 발급, 목록, 폐기, 인증을 맡는다.
 *
 * <p>토큰은 profile 만 증명한다(ADR-032). profile 이 빈 토큰은 인증하지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentTokenService implements ProfileTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AgentTokenRepository tokens;
    private final Clock clock;


    /**
     * profile 에 묶인 새 토큰을 발급한다. 그 profile 에 에이전트가 있는지는 보지 않는다.
     *
     * <p>부르는 쪽 트랜잭션과 떼어 곧바로 커밋한다. profile 을 만드는 쪽은 행 잠금을 쥔 트랜잭션 안에서
     * 부르는데, 발급이 그 트랜잭션에 묶이면 커밋 전 몇 초 동안 Hermes 가 새 토큰으로 붙어도 인증이 실패한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IssuedToken issue(String profileName, String label) {
        requireProfileName(profileName);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        AgentToken saved = tokens.save(AgentToken.issueFor(profileName, hash(raw), label));
        return new IssuedToken(AgentTokenView.of(saved), raw);
    }


    /** {@link #issue} 와 같다. profile 을 만드는 {@code agent} 에게 토큰 번호와 원문만 준다. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IssuedProfileToken issueForProfile(String profileName, String label) {
        IssuedToken issued = issue(profileName, label);
        return new IssuedProfileToken(issued.token().id(), issued.rawToken());
    }


    public List<AgentTokenView> list() {
        return tokens.findAll().stream().map(AgentTokenView::of).toList();
    }


    @Transactional
    public void revoke(Long id) {
        tokens.findById(id)
            .orElseThrow(() -> new ApiException(ErrorCode.MEMORY_NOT_FOUND, "no such token"))
            .revoke(clock.instant());
    }


    /**
     * 방금 발급한 토큰 하나를 폐기한다. 이미 폐기했거나 없으면 아무것도 하지 않는다.
     *
     * <p>profile 을 만들지 못했을 때 그 토큰만 거둔다. 같은 이름의 profile 이 이미 있으면 그 profile 의 토큰은 살아 있어야 하므로
     * {@link #revokeAllFor} 를 쓰지 않는다. 부르는 쪽 트랜잭션이 되돌려져도 폐기가 남도록 곧바로 커밋한다.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeIssued(Long id) {
        tokens.findById(id)
            .filter(token -> token.revokedAt() == null)
            .ifPresent(token -> token.revoke(clock.instant()));
    }


    /**
     * 그 profile 에 묶인 폐기 안 된 토큰을 모두 폐기한다. 없으면 아무것도 하지 않는다.
     *
     * <p>부르는 쪽 트랜잭션과 떼어 곧바로 커밋한다. profile 을 거두다 바깥 트랜잭션이 되돌려져도 폐기는
     * 남아야, 거두지 못한 profile 에 남은 연결이 Memory 와 결과물에 닿지 못한다.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllFor(String profileName) {
        Instant now = clock.instant();
        tokens.findByProfileNameAndRevokedAtIsNull(profileName).forEach(token -> token.revoke(now));
    }


    /**
     * 방금 발급한 토큰을 폐기하고, 그 토큰으로 부른 profile 만들기의 결과를 모른다고 적는다.
     *
     * <p>적어 두면 그 profile 을 지금 거두지 못해도 다음 만들기가 거둔다. 거절된 만들기에는 쓰지 않는다. 거절된 이름의 profile 은 남의 것일 수 있다.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeUnconfirmed(Long id) {
        tokens.findById(id).ifPresent(token -> {
            token.revoke(clock.instant());
            token.markCreateUnconfirmed();
        });
    }


    /** 결과를 모르던 만들기를 거뒀다고 적는다. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void settleUnconfirmed(String profileName) {
        tokens.findByProfileNameAndLabel(profileName, AgentToken.UNCONFIRMED_CREATE_LABEL).forEach(AgentToken::settleUnconfirmedCreate);
    }


    /**
     * 그 이름으로 만들다 결과를 모른 채 끝났고 아직 거두지 못한 것이 있는지 본다.
     *
     * <p>적기와 폐기가 따로 커밋되므로 읽기도 새 트랜잭션에서 한다. 부르는 쪽 트랜잭션의 스냅샷으로 읽으면 방금 커밋한 것이 보이지 않는다.
     * {@link #hasLiveToken} 도 같다.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean hasUnconfirmedCreate(String profileName) {
        return tokens.existsByProfileNameAndLabel(profileName, AgentToken.UNCONFIRMED_CREATE_LABEL);
    }


    /** 그 profile 에 폐기하지 않은 토큰이 있는지 본다. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean hasLiveToken(String profileName) {
        return tokens.existsByProfileNameAndRevokedAtIsNull(profileName);
    }


    /**
     * 토큰 원문을 인증한다.
     *
     * <p>토큰이 있고, 폐기되지 않았고, profile 이 묶였을 때만 통과시키고 사용 시각을 남긴다. profile 이 빈 토큰은
     * 경고 로그를 남기고 거절한다.
     *
     * @throws ApiException {@link ErrorCode#UNAUTHENTICATED}. 없거나 폐기됐거나 profile 이 빈 토큰일 때
     */
    @Transactional
    public McpPrincipal authenticate(String raw) {
        String tokenHash = hash(raw);
        AgentToken token = tokens.findByTokenHash(tokenHash)
            .filter(value -> value.revokedAt() == null)
            .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "invalid agent token"));
        if (token.profileName() == null) {
            log.warn("profile 이 묶이지 않은 옛 MCP 토큰을 거절했다 tokenId={}", token.id());
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "invalid agent token");
        }
        token.markUsed(clock.instant());
        return new McpPrincipal(token.id(), token.profileName(), tokenHash);
    }


    public static String hash(String raw) {
        return Sha256.hex(Objects.requireNonNull(raw));
    }


    private static void requireProfileName(String profileName) {
        if (!HermesProfileName.isValid(profileName)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "profile name is invalid");
        }
    }
}
