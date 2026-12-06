package com.bifos.assistant.user.application;

import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.TokenUserResolver;
import com.bifos.assistant.user.domain.AppUser;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 웹 토큰이 가리키는 주소를, 꺼지지 않았을 때만 저장된 사용자로 바꾼다.
 *
 * <p>{@code ControlPlaneJwtFilter} 가 매 요청 부른다. 허용 목록은 로그인할 때만 확인하므로, 관리자가 끈
 * 사용자를 여기서 요청마다 걸러 낸다(ADR-059).
 */
@Service
@Slf4j
public class AllowedUserResolver implements TokenUserResolver {

    private final SignInRevocation signInRevocation;
    private final UserProvisioningService provisioning;
    /** 매 요청의 판정을 언제나 새 트랜잭션에서 돌린다. 중복 키 뒤 다시 읽기가 앞 트랜잭션에 섞이지 않아야 한다. */
    private final TransactionTemplate newTransaction;


    public AllowedUserResolver(
        SignInRevocation signInRevocation, UserProvisioningService provisioning, PlatformTransactionManager transactionManager) {
        this.signInRevocation = signInRevocation;
        this.provisioning = provisioning;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }


    /**
     * 꺼진 주소면 비어 있는 값을, 아니면 {@link UserProvisioningService#resolve} 의 사용자를 돌려준다.
     *
     * <p>허용 목록의 줄이 꺼져 있을 때만 막고, 줄이 없는 주소는 막지 않는다. 판정을 먼저 하므로 꺼진
     * 주소로는 {@code app_user} 를 찾지도 만들지도 않는다. 두 조회는 같은 트랜잭션에서 돈다.
     */
    @Transactional
    public Optional<AppUser> resolveAllowed(String email, String displayName) {
        if (signInRevocation.revoked(email)) {
            return Optional.empty();
        }
        AppUser user = provisioning.resolve(email, displayName);
        // 평가 전용 사용자는 로그인하지 않는다. 그 주소로 서명된 토큰이 생겨도 매 요청에서 막는다(docs/features/admin/agent-quality/design.md).
        return user.evaluation() ? Optional.empty() : Optional.of(user);
    }


    /**
     * {@link #resolveAllowed} 의 사용자를 인증 주체로 바꿔 돌려준다. 꺼진 주소면 비어 있는 값이다.
     *
     * <p>판정과 조회는 새 트랜잭션 하나에서 돈다. 처음 로그인한 사람의 화면은 요청 여럿을 거의 함께 보내므로, 둘이 모두
     * 사용자가 없다고 읽고 함께 만들 수 있다. 늦은 쪽은 {@code uk_app_user_email} 에 걸리고 그 트랜잭션은 되돌릴 수밖에 없다.
     * 같은 트랜잭션에서 다시 읽으면 MySQL 의 REPEATABLE READ 가 처음 읽은 시점을 보여 줘 먼저 만든 줄이 보이지 않는다. 그래서
     * 새 트랜잭션에서 한 번만 다시 판정한다. 다시 판정은 먼저 만든 사용자를 읽으므로 첫 로그인 리스너는 실제로 저장한 쪽에서만 돈다.
     */
    @Override
    public Optional<CurrentUser> resolveCurrentUser(String email, String displayName) {
        try {
            return newTransaction.execute(status -> currentUser(email, displayName));
        } catch (DataIntegrityViolationException integrityViolation) {
            // 대개 첫 로그인 경합이지만 다른 제약일 수도 있다. 다시 판정이 또 실패하면 그 예외가 그대로 나간다. 이메일과 SQL 메시지는 남기지 않는다.
            log.info("retrying the token user after an integrity violation, usually a concurrent first sign-in");
            return newTransaction.execute(status -> currentUser(email, displayName));
        }
    }


    private Optional<CurrentUser> currentUser(String email, String displayName) {
        return resolveAllowed(email, displayName)
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()));
    }
}
