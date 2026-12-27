package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.application.port.ProfileProvisioning;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.application.HermesProfileProvisioner;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@code agent} 가 둔 port 둘을 profile 만들기와 허용 목록 조회가 채우는지 확인한다(ADR-20261202 / package-layer-direction). */
@BackendIntegrationTest
class AgentPortsWiringTest {

    @Autowired
    ProfileProvisioning provisioning;

    @Autowired
    ReservedProfileNames reservedProfileNames;

    @Autowired
    AllowedPersonRepository people;

    private final List<AllowedPerson> saved = new ArrayList<>();


    @AfterEach
    void tearDown() {
        people.deleteAll(saved);
        saved.clear();
    }


    @Test
    @DisplayName("profile 을 만들고 거두는 port 는 HermesProfileProvisioner 가 채운다")
    void wiresProfileProvisioningToHermesProfileProvisioner() {
        assertThat(provisioning).isInstanceOf(HermesProfileProvisioner.class);
    }


    @Test
    @DisplayName("허용 목록에 저장한 profile 이름은 쥐고 있다고 답한다")
    void reportsProfileNameHeldByAllowedPerson() {
        String profile = uniqueProfile();
        saved.add(people.save(AllowedPerson.of(profile + "@example.com", "x", profile)));

        assertThat(reservedProfileNames.reservedByPerson(profile))
            .as("허용 목록에 저장한 profile %s", profile)
            .isTrue();
    }


    @Test
    @DisplayName("허용 목록에 없는 profile 이름은 쥐고 있지 않다고 답한다")
    void reportsProfileNameAbsentFromAllowedPeopleAsFree() {
        String profile = uniqueProfile();

        assertThat(reservedProfileNames.reservedByPerson(profile))
            .as("허용 목록에 없는 profile %s", profile)
            .isFalse();
    }


    private static String uniqueProfile() {
        return "ports-" + UUID.randomUUID();
    }
}
