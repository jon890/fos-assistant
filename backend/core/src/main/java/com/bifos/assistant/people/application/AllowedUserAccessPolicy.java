package com.bifos.assistant.people.application;

import com.bifos.assistant.people.domain.AllowedPerson;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 허용 목록에 켜져 있는 사용자인지 {@link SignInPolicy#enabled} 로 답한다.
 *
 * <p>다른 기능이 {@code people}을 직접 쓰지 않도록 {@code shared.auth}의 접근 판정 인터페이스를 구현한다(ADR-059). 구글 로그인 판정
 * {@link SignInPolicy#admit} 과 달리 평가 전용 사용자를 사람처럼 판정한다(docs/features/admin/evaluation-user-access/design.md).
 */
@Component
@RequiredArgsConstructor
public class AllowedUserAccessPolicy implements UserAccessPolicy {

    private final AppUserRepository users;
    private final SignInPolicy signInPolicy;
    private final AllowedPersonRepository people;


    @Override
    @Transactional(readOnly = true)
    public boolean allowed(Long userId) {
        return users.findById(userId)
            .map(AppUser::email)
            .flatMap(signInPolicy::enabled)
            .isPresent();
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allowedForUpdate(Long userId) {
        return users.findById(userId)
            .map(AppUser::email)
            .filter(email -> !email.isBlank())
            .flatMap(email -> people.findByEmailForUpdate(AllowedPerson.normalizeEmail(email)))
            .map(AllowedPerson::enabled)
            .orElse(false);
    }
}
