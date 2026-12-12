package com.bifos.assistant.shared.auth;

import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.crypto.SecretKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * 웹 계층이 OAuth 로그인 뒤에 만들어 준 수명이 짧은 토큰을 받는다.
 *
 * <p>토큰은 누구인지만 담는다. 어느 Hermes profile 을 돌릴 수 있는지, 어느 memory 를 볼 수 있는지 같은
 * 권한 판정은 모두 뒤에서 데이터베이스 상태로 한다.
 *
 * <p>관리자가 허용 목록에서 끈 사용자의 토큰은 요청마다 여기서 거절한다(ADR-059). 허용 목록은 로그인할
 * 때만 확인하므로, 여기서 막지 않으면 세션이 남은 동안 모든 사용자 API 가 열려 있다. 인증 없이 지나가게
 * 두면 Spring Security 가 403 으로 답해 웹이 꺼진 것을 구분하지 못하므로, 401 과
 * {@code ACCESS_REVOKED} 를 이 필터가 직접 쓴다. 서명이 틀린 토큰은 전과 같이 인증 없이 지나간다.
 *
 * <p>사용자를 찾다가 예상하지 못한 예외가 나면 500 과 {@code INTERNAL_ERROR} 도 이 필터가 직접 쓴다. 필터 밖으로 던지면
 * {@code GlobalExceptionHandler} 를 거치지 않고 ERROR 디스패치로 넘어가는데, 그 요청은 인증이 없어 Spring Security 가
 * 403 으로 답한다. 웹은 그 403 을 서버 결함과 구분하지 못한다.
 */
@Component
@Slf4j
public class ControlPlaneJwtFilter extends OncePerRequestFilter {
    private static final String BEARER = "Bearer ";
    private static final String BROWSER_GATEWAY_PREFIX = "/internal/browser-gateway/";
    private static final String DEPLOY_INTAKE_PREFIX = "/internal/ops/deploy-intake/";
    private static final String CONNECTOR_RELAY_PREFIX = "/internal/connector-relay/";
    private static final String CONNECTOR_TOKEN_PREFIX = "/internal/connector-token/";

    /**
     * 이 필터가 해석하지 않는 경로다.
     *
     * <p>{@code /mcp} 와 하위 에이전트 session 등록 경로 {@code /internal/hermes/session-bindings/subagent} 와
     * 커넥터 도구 호출 판정 경로 {@code /internal/hermes/connector-policy} 는
     * 장기 토큰을 쓰는 다른 인증 경계다. {@code /api/v1/signin/} 아래는 아직
     * 사용자가 없는 시점에 돌므로 여기를 지나면 안 된다. 이 필터는 토큰을 받으면 그 자리에서
     * {@code app_user} 를 만들고, 그러면 허용되지 않은 주소로도 사용자가 생긴다. 그 경로는 토큰을
     * 스스로 검사한다.
     * {@code /internal/browser-gateway/} 아래는 커넥터가 부르는 브라우저 중계이고, 경로에 든 접근 표식이 인증이다. 하위 경로가 많아
     * 접두사로 건너뛴다. {@code /internal/connector-token/} 아래는 단추로 연결한 플러그인이 부르는 토큰 통로이고 같은 까닭으로 건너뛴다.
     *
     * <p>꺼진 사용자를 401 로 거절하는 판정도 이 경로들에는 걸리지 않는다. 그 밖의 경로는
     * {@code permitAll} 이어도 이 필터가 막는다.
     */
    private static final Set<String> UNFILTERED_PATHS = Set.of(
        "/mcp",
        "/internal/hermes/session-bindings/subagent",
        "/internal/hermes/session-bindings/subagent/stop",
        "/internal/hermes/connector-policy",
        "/internal/hermes/connector-handoff",
        "/internal/hermes/tool-guard",
        "/internal/hermes/attachment-inspect",
        "/internal/hermes/attachment-inspect/validate",
        "/internal/hermes/generated-image",
        "/internal/hermes/image-source",
        "/internal/hermes/found-links",
        "/internal/hermes/product-page-browser",
        "/internal/hermes/run-trace",
        "/internal/hermes/model-trace",
        "/internal/hermes/quality-model-calls",
        "/api/v1/signin/allowed",
        "/api/v1/signin/completed");


    /** 토큰 하나를 판정한 결과다. */
    private enum TokenOutcome {
        /** 사용자를 인증으로 올렸다. */
        AUTHENTICATED,
        /** 서명이 틀렸거나 주소가 없어 인증 없이 지나간다. */
        ANONYMOUS,
        /** 관리자가 허용 목록에서 끈 사용자다. 401 로 거절한다. */
        REVOKED
    }


    private final SecretKey key;
    private final TokenUserResolver users;
    private final ObjectMapper json;


    public ControlPlaneJwtFilter(AuthProperties properties, TokenUserResolver users, ObjectMapper json) {
        this.key = Keys.hmacShaKeyFor(properties.jwtSecret().getBytes(StandardCharsets.UTF_8));
        this.users = users;
        this.json = json;
    }


    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return UNFILTERED_PATHS.contains(uri)
            || ("POST".equals(request.getMethod()) && "/internal/connector-executions/claim".equals(uri))
            || ("POST".equals(request.getMethod()) && "/internal/connector-executions/support".equals(uri))
            || ("POST".equals(request.getMethod()) && "/internal/content-draft-jobs/authorize".equals(uri))
            // 실행기가 부르는 연결 값 받기다. 본문의 일회용 값 표식이 인증이다(docs/features/platform/user-secret-store/design.md).
            || ("POST".equals(request.getMethod()) && "/internal/connector-values".equals(uri))
            || ("GET".equals(request.getMethod()) && "/internal/ops/connector-restart".equals(uri))
            || ("GET".equals(request.getMethod()) && "/internal/ops/browser-images".equals(uri))
            // 운영 배포의 받지 않기 요청이다. controller 가 서비스 Bearer 를 인증한다(무중단 배포 설계).
            || uri.startsWith(DEPLOY_INTAKE_PREFIX)
            // 원격 플러그인의 Control Plane 중계다. 경로의 서명한 표식이 바인딩을 정한다.
            || uri.startsWith(CONNECTOR_RELAY_PREFIX)
            || uri.startsWith(BROWSER_GATEWAY_PREFIX)
            || uri.startsWith(CONNECTOR_TOKEN_PREFIX);
    }


    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith(BEARER)) {
            TokenOutcome outcome;
            try {
                outcome = authenticate(header.substring(BEARER.length()).trim());
            } catch (RuntimeException ex) {
                // 메시지에는 이메일이나 SQL 값이 섞일 수 있어 예외 종류와 위치만 남긴다.
                log.error("failed to resolve the token user cause={}", FailureCause.summarize(ex));
                SecurityContextHolder.clearContext();
                writeError(response, ErrorCode.INTERNAL_ERROR, "internal error");
                return;
            }
            if (outcome == TokenOutcome.REVOKED) {
                log.warn("rejected a revoked user");
                writeError(response, ErrorCode.ACCESS_REVOKED, "access was revoked");
                return;
            }
        }
        chain.doFilter(request, response);
    }


    /**
     * 토큰이 가리키는 사용자를 인증으로 올린다.
     *
     * <p>서명이 틀렸거나 주소가 없는 토큰은 인증을 올리지 않고 {@code ANONYMOUS} 를 돌려줘, 요청이 인증
     * 없이 지나가게 한다. 토큰 해석의 실패는 여기서 끝낸다. 밖으로 나가는 예외는 사용자를 찾다 난 것뿐이다.
     */
    private TokenOutcome authenticate(String token) {
        Claims claims = claimsOf(token);
        if (claims == null) {
            return TokenOutcome.ANONYMOUS;
        }
        String email = claims.getSubject();
        String name = claims.get("name", String.class);
        if (email == null || email.isBlank()) {
            return TokenOutcome.ANONYMOUS;
        }
        Optional<CurrentUser> allowed = users.resolveCurrentUser(email, name == null || name.isBlank() ? email : name);
        if (allowed.isEmpty()) {
            return TokenOutcome.REVOKED;
        }
        CurrentUser principal = allowed.get();
        var authentication = new UsernamePasswordAuthenticationToken(
            principal,
            null,
            List.of(new SimpleGrantedAuthority(
                "ROLE_" + principal.role().name())));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return TokenOutcome.AUTHENTICATED;
    }


    /** 서명을 확인한 토큰의 내용이다. 해석하지 못하면 {@code null} 이다. 빈 토큰은 jjwt 가 {@code IllegalArgumentException} 으로 거절한다. */
    private Claims claimsOf(String token) {
        try {
            return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        } catch (ExpiredJwtException ex) {
            // 세션이 남은 화면이 만료된 토큰을 보내는 것은 흔한 일이라 DEBUG 로만 남긴다.
            log.debug("rejected an expired control plane token");
            return null;
        } catch (JwtException ex) {
            // 메시지에 토큰 머리의 내용이 섞일 수 있어 종류만 남긴다.
            log.warn("rejected a control plane token type={}", ex.getClass().getSimpleName());
            return null;
        } catch (IllegalArgumentException ex) {
            log.warn("rejected an empty control plane token");
            return null;
        }
    }


    /**
     * 오류 코드의 상태와 본문을 직접 쓴다.
     *
     * <p>{@code sendError} 를 쓰지 않는다. ERROR 디스패치가 돌아 본문이 바뀐다.
     */
    private void writeError(HttpServletResponse response, ErrorCode code, String message) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(code.response(message)));
    }
}
