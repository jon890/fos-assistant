package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.user.application.SignInPolicy;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 허용 목록이 누구를 들여보내고 누구를 막는지 확인한다. */
@BackendIntegrationTest
class SignInPolicyTest {

    @Autowired
    SignInPolicy policy;

    @Autowired
    UserAccessPolicy access;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TransactionTemplate transactions;


    @BeforeEach
    void setUp() {
        people.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("목록에 있고 켜진 주소는 profile 과 함께 통과한다")
    void passesListedEnabledAddressWithProfile() {
        people.save(AllowedPerson.of("mom@example.com", "엄마", "mom"));

        assertThat(policy.admit("mom@example.com"))
            .get()
            .extracting(AllowedPerson::displayName, AllowedPerson::hermesProfile)
            .containsExactly("엄마", "mom");
    }


    @Test
    @DisplayName("목록에 없는 주소는 거절한다")
    void rejectsAddressNotInList() {
        people.save(AllowedPerson.of("mom@example.com", "엄마", "mom"));

        assertThat(policy.admit("stranger@example.com")).isEmpty();
    }


    @Test
    @DisplayName("목록에 있어도 꺼진 주소는 거절한다")
    void rejectsListedButDisabledAddress() {
        AllowedPerson left = people.save(AllowedPerson.of("mom@example.com", "엄마", "mom"));
        left.disable();
        people.save(left);

        assertThat(policy.admit("mom@example.com")).isEmpty();
    }


    @Test
    @DisplayName("대문자가 섞인 주소도 같은 사람으로 찾는다")
    void findsSamePersonForAddressWithUppercase() {
        people.save(AllowedPerson.of("mom@example.com", "엄마", "mom"));

        assertThat(policy.admit("Mom@Example.com"))
            .get()
            .extracting(AllowedPerson::hermesProfile)
            .isEqualTo("mom");
    }


    @Test
    @DisplayName("대문자가 섞인 주소로 넣어도 중복 검사에 걸린다")
    void uppercaseAddressStillHitsDuplicateCheck() {
        people.save(AllowedPerson.of("MOM@Example.com", "엄마", "mom"));

        assertThat(people.existsByEmail(AllowedPerson.normalizeEmail("mom@example.com")))
            .isTrue();
    }


    @Test
    @DisplayName("빈 주소는 거절한다")
    void rejectsBlankAddress() {
        assertThat(policy.admit("")).isEmpty();
    }


    @Test
    @DisplayName("평가 전용 사용자 주소는 구글 로그인 판정과 완료 기록에서 막지만 꺼진 주소로 보지 않는다")
    void evaluationAddressCannotSignInButIsNotRevoked() {
        String email = "evaluation@quality.invalid";
        people.save(AllowedPerson.of(email, "평가 사용자", "eval-check"));
        AppUser saved = users.save(AppUser.of(email, "평가 사용자", 1L, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));

        assertThat(policy.admit(email)).isEmpty();
        assertThat(policy.recordCompletion(email)).isFalse();
        // 예약 작업 발화가 이 판정으로 주인을 확인하므로 평가 사용자를 막지 않는다.
        assertThat(policy.revoked(email)).isFalse();
        assertThat(policy.enabled(email)).isPresent();
    }


    @Test
    @DisplayName("사용자 접근 판정은 허용 목록 줄이 켜진 평가 전용 사용자를 사람처럼 들여보내고 자격을 잃은 사용자로 보지 않는다")
    void evaluationUserIsAllowedLikePerson() {
        String email = "evaluation@quality.invalid";
        people.save(AllowedPerson.of(email, "평가 사용자", "eval-check"));
        AppUser saved = users.save(AppUser.of(email, "평가 사용자", 1L, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));

        assertThat(access.allowed(saved.id())).isTrue();
        assertThat(access.revoked(saved.id())).isFalse();
    }


    @Test
    @DisplayName("평가 전용 사용자도 허용 목록 줄을 끄면 자격을 잃은 사용자로 보아 브라우저 점검이 끈다")
    void disabledEvaluationUserIsRevoked() {
        String email = "evaluation@quality.invalid";
        AllowedPerson row = people.save(AllowedPerson.of(email, "평가 사용자", "eval-check"));
        row.disable();
        people.save(row);
        AppUser saved = users.save(AppUser.of(email, "평가 사용자", 1L, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));

        assertThat(access.revoked(saved.id())).isTrue();
        assertThat(access.allowed(saved.id())).isFalse();
    }


    @Test
    @DisplayName("평가 전용 사용자도 사람처럼 허용 목록 줄이 없으면 자격을 잃은 사용자로 본다")
    void evaluationUserWithoutListRowIsRevoked() {
        AppUser saved = users.save(AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));

        assertThat(access.allowed(saved.id())).isFalse();
        assertThat(access.revoked(saved.id())).isTrue();
    }


    @Test
    @DisplayName("사용자 접근 판정은 꺼진 사용자와 없는 사용자를 자격을 잃은 사용자로 보고 켜진 사용자는 아니다")
    void disabledAndMissingUsersAreRevoked() {
        people.save(AllowedPerson.of("mom@example.com", "엄마", "mom"));
        AllowedPerson left = people.save(AllowedPerson.of("dad@example.com", "아빠", "dad"));
        left.disable();
        people.save(left);
        AppUser mom = users.save(AppUser.of("mom@example.com", "엄마", 1L, UserRole.MEMBER));
        AppUser dad = users.save(AppUser.of("dad@example.com", "아빠", 1L, UserRole.MEMBER));

        assertThat(access.revoked(mom.id())).isFalse();
        assertThat(access.revoked(dad.id())).isTrue();
        assertThat(access.revoked(dad.id() + 1000)).isTrue();
    }
}
