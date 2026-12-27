package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.user.application.FirstAdminBootstrap;
import com.bifos.assistant.agent.application.HermesProfileProvisioner;
import com.bifos.assistant.user.application.PersonRegistrar;
import com.bifos.assistant.user.application.port.PersonProfiles;
import com.bifos.assistant.user.application.dto.PersonSnapshot;
import com.bifos.assistant.user.config.FirstAdminProperties;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LogCapture;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 허용 목록이 비었을 때 설정값의 첫 관리자를 한 번 넣는지 본다.
 *
 * <p>여러 인스턴스의 동시 기동은 스레드 대기 없이 두 순서로 나눠 재현한다(rule-68). 하나는 늦은 인스턴스가 먼저 넣은 뒤에 목록을 읽는
 * 순서이고, 다른 하나는 둘 다 빈 목록을 읽은 뒤 한쪽이 먼저 넣는 순서다.
 */
@BackendIntegrationTest
class FirstAdminBootstrapTest {

    private static final String EMAIL = "first-admin@example.com";
    private static final String NAME = "관리자";
    private static final String PROFILE = "first-admin";
    private static final FirstAdminProperties COMPLETE = new FirstAdminProperties(EMAIL, NAME, PROFILE);

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentRepository agents;

    @Autowired
    PersonProfiles personProfiles;

    @Autowired
    PersonRegistrar registrar;

    @Autowired
    HermesProfileProvisioner profiles;


    @BeforeEach
    void setUp() {
        doNothing().when(profiles).provision(any());
        doNothing().when(profiles).deprovision(any());
        people.deleteAll();
        agents.deleteAll();
    }


    private FirstAdminBootstrap bootstrapWith(FirstAdminProperties properties) {
        return new FirstAdminBootstrap(properties, people, registrar);
    }


    @Test
    @DisplayName("허용 목록이 비어 있으면 설정값의 사람을 넣고 profile 을 만든다")
    void addsConfiguredPersonWhenListIsEmpty() {
        boolean added = bootstrapWith(COMPLETE).bootstrap();

        assertThat(added).isTrue();
        verify(profiles).provision(PROFILE);
        assertThat(people.findByEmailAndEnabledTrue(EMAIL))
            .get()
            .extracting(AllowedPerson::displayName, AllowedPerson::hermesProfile)
            .containsExactly(NAME, PROFILE);
    }


    @Test
    @DisplayName("허용 목록에 누가 있으면 설정값이 있어도 넣지 않는다")
    void addsNothingWhenListHasSomeone() {
        people.save(AllowedPerson.of("someone@example.com", "누군가", "someone"));

        boolean added = bootstrapWith(COMPLETE).bootstrap();

        assertThat(added).isFalse();
        assertThat(people.existsByEmail(EMAIL)).isFalse();
        verify(profiles, never()).provision(any());
    }


    @Test
    @DisplayName("설정값 일부가 빠지면 넣지 않고 값 없이 경고 한 줄을 남긴다")
    void warnsWithoutValuesWhenConfigIsPartial() {
        try (LogCapture logs = LogCapture.of(FirstAdminBootstrap.class)) {
            boolean added = bootstrapWith(new FirstAdminProperties(EMAIL, " ", PROFILE)).bootstrap();

            assertThat(added).isFalse();
            assertThat(people.count()).isZero();
            verify(profiles, never()).provision(any());
            assertThat(logs.messages(Level.WARN)).singleElement().asString()
                .doesNotContain(EMAIL)
                .doesNotContain(PROFILE);
        }
    }


    @Test
    @DisplayName("설정값이 모두 비었으면 넣지 않는다")
    void addsNothingWhenConfigIsEmpty() {
        boolean added = bootstrapWith(new FirstAdminProperties(null, "", null)).bootstrap();

        assertThat(added).isFalse();
        assertThat(people.count()).isZero();
        verify(profiles, never()).provision(any());
    }


    @Test
    @DisplayName("넣었을 때도 실패했을 때도 로그에 메일 주소를 남기지 않는다")
    void neverLogsEmail() {
        List<String> messages = new ArrayList<>();
        try (LogCapture logs = LogCapture.of(FirstAdminBootstrap.class, Level.DEBUG);
            LogCapture registrarLogs = LogCapture.of(PersonRegistrar.class, Level.DEBUG)) {
            bootstrapWith(COMPLETE).bootstrap();
            people.deleteAll();
            doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down")).when(profiles).provision(PROFILE);
            bootstrapWith(COMPLETE).bootstrap();
            for (Level level : List.of(Level.DEBUG, Level.INFO, Level.WARN, Level.ERROR)) {
                messages.addAll(logs.messages(level));
                messages.addAll(registrarLogs.messages(level));
            }
        }

        assertThat(messages).hasSizeGreaterThanOrEqualTo(2).noneMatch(message -> message.contains(EMAIL));
    }


    /** Hermes 가 답하지 않아 profile 을 못 만들면 행을 남기지 않고, 다음 기동이 빈 목록을 보고 다시 시도할 수 있다. */
    @Test
    @DisplayName("profile 만들기가 실패하면 행을 남기지 않고 기동을 멈추지 않는다")
    void leavesNoRowWhenProfileCreationFails() {
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down")).when(profiles).provision(PROFILE);

        boolean added = bootstrapWith(COMPLETE).bootstrap();

        assertThat(added).isFalse();
        assertThat(people.count()).isZero();
    }


    @Test
    @DisplayName("먼저 뜬 인스턴스가 넣은 뒤 목록을 읽은 인스턴스는 넣지 않는다")
    void laterInstanceSeesRowAddedByEarlierOne() {
        FirstAdminBootstrap later = bootstrapWith(COMPLETE);
        List<Boolean> laterResult = new ArrayList<>();
        // 앞 인스턴스가 행을 저장하고 profile 을 만드는 사이에 뒤 인스턴스가 기동한다.
        doAnswer(invocation -> {
            laterResult.add(later.bootstrap());
            return null;
        }).when(profiles).provision(PROFILE);

        boolean earlierAdded = bootstrapWith(COMPLETE).bootstrap();

        assertThat(earlierAdded).isTrue();
        assertThat(laterResult).containsExactly(false);
        assertThat(people.count()).isOne();
        verify(profiles, times(1)).provision(PROFILE);
    }


    @Test
    @DisplayName("둘 다 빈 목록을 읽은 뒤 한쪽이 먼저 넣으면 다른 쪽은 넣지 않는다")
    void bothSeeEmptyListButOnlyOneAdds() {
        FirstAdminBootstrap earlier = bootstrapWith(COMPLETE);
        List<Boolean> earlierResult = new ArrayList<>();
        // 뒤 인스턴스가 빈 목록을 읽고 넣기 직전에, 앞 인스턴스가 끝까지 넣는다.
        PersonRegistrar racing = new PersonRegistrar(people, personProfiles) {
            @Override
            public PersonSnapshot register(String email, String displayName, String hermesProfile) {
                earlierResult.add(earlier.bootstrap());
                return super.register(email, displayName, hermesProfile);
            }
        };

        boolean laterAdded = new FirstAdminBootstrap(COMPLETE, people, racing).bootstrap();

        assertThat(earlierResult).containsExactly(true);
        assertThat(laterAdded).isFalse();
        assertThat(people.count()).isOne();
        verify(profiles, times(1)).provision(PROFILE);
    }


    /** 둘이 정말 동시에 넣으면 중복 검사를 함께 지나고, 늦은 쪽은 메일 주소 유일 제약에 걸린다. */
    @Test
    @DisplayName("유일 제약에 걸린 인스턴스는 넣지 않고 기동을 이어 간다")
    void instanceHittingUniqueConstraintSkips() {
        PersonRegistrar collided = new PersonRegistrar(people, personProfiles) {
            @Override
            public PersonSnapshot register(String email, String displayName, String hermesProfile) {
                people.saveAndFlush(AllowedPerson.of(email, displayName, hermesProfile));
                return PersonSnapshot.of(people.saveAndFlush(AllowedPerson.of(email, displayName, "other-" + hermesProfile)));
            }
        };

        boolean added = new FirstAdminBootstrap(COMPLETE, people, collided).bootstrap();

        assertThat(added).isFalse();
        assertThat(people.count()).isOne();
    }
}
