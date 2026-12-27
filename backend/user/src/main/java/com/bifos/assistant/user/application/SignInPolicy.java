package com.bifos.assistant.user.application;

import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.application.port.SignInRevocation;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메일 주소 하나의 로그인 허용 여부를 판정하고 로그인 완료 시각을 기록한다.
 *
 * <p>사용자는 만들지 않는다. 로그인 판정은 아직 아무 사용자도 없는 시점에 돌고, 완료 기록도 허용 목록만
 * 조건부로 갱신한다.
 */
@Service
@RequiredArgsConstructor
public class SignInPolicy implements SignInRevocation {

    private final AllowedPersonRepository people;
    private final AppUserRepository users;
    private final Clock clock;


    /** 구글 로그인으로 들어와도 되면 그 사람을, 아니면 비어 있는 값을 돌려준다. 평가 전용 사용자는 {@link #enabled} 가 있어도 거절한다. */
    @Transactional(readOnly = true)
    public Optional<AllowedPerson> admit(String email) {
        if (email == null || email.isBlank() || evaluation(AllowedPerson.normalizeEmail(email))) {
            return Optional.empty();
        }
        return enabled(email);
    }


    /**
     * 그 주소에 켜진 허용 목록 줄이 있으면 돌려준다. 평가 전용 사용자인지는 보지 않는다.
     *
     * <p>로그인이 아닌 접근 판정이 쓴다. 평가 전용 사용자도 일반 토큰과 웹 세션으로 사람처럼 들어온다
     * (docs/features/admin/evaluation-user-access/design.md 의 「로그인 판정과 접근 판정」).
     */
    @Transactional(readOnly = true)
    public Optional<AllowedPerson> enabled(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return people.findByEmailAndEnabledTrue(AllowedPerson.normalizeEmail(email));
    }


    /**
     * 그 주소의 줄이 꺼져 있는가.
     *
     * <p>평가 전용 사용자도 사람처럼 줄이 꺼졌을 때만 참이다. 예약 작업 발화와 매 요청 인증이 이 판정을 쓴다. 평가 전용 사용자의 구글 로그인은
     * {@link #admit} 과 {@link #recordCompletion} 이 따로 막는다.
     *
     * <p>줄이 없으면 거짓이다(ADR-059).
     */
    @Override
    @Transactional(readOnly = true)
    public boolean revoked(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        return people.existsByEmailAndEnabledFalse(AllowedPerson.normalizeEmail(email));
    }


    /** 로그인 완료 시각을 기록한다. 허용하지 않은 주소는 거절한다. */
    @Transactional
    public boolean recordCompletion(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        String normalized = AllowedPerson.normalizeEmail(email);
        if (evaluation(normalized)) {
            return false;
        }
        if (people.updateLastLoginAtIfNewer(normalized, clock.instant()) > 0) {
            return true;
        }
        return people.findByEmailAndEnabledTrue(normalized).isPresent();
    }


    /** 평가 전용 사용자의 주소인가. 평가 전용 사용자는 구글 로그인을 하지 않고 운영 쪽이 만든 토큰과 웹 세션으로만 들어온다. */
    private boolean evaluation(String normalizedEmail) {
        return users.findAllByNormalizedEmail(normalizedEmail).stream().anyMatch(AppUser::evaluation);
    }
}
