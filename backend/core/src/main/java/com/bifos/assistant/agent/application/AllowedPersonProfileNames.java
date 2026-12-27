package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.user.infra.projection.UserHermesProfileRow;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * {@code user} 의 허용 목록이 쥔 profile 이름을 읽는다.
 *
 * <p>트랜잭션을 따로 열지 않는다. 에이전트를 만드는 쪽의 트랜잭션 안에서 돈다.
 */
@Service
@RequiredArgsConstructor
public class AllowedPersonProfileNames implements ReservedProfileNames {

    private final AllowedPersonRepository allowedPeople;


    @Override
    public boolean reservedByPerson(String profileName) {
        return allowedPeople.existsByHermesProfile(profileName);
    }


    @Override
    public Optional<String> profileOf(String email) {
        return allowedPeople.findByEmailAndEnabledTrue(AllowedPerson.normalizeEmail(email)).map(AllowedPerson::hermesProfile);
    }


    @Override
    public Map<Long, String> profilesOfUsers(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return allowedPeople.findProfilesOfUsers(userIds).stream()
            .collect(Collectors.toMap(UserHermesProfileRow::getUserId, UserHermesProfileRow::getProfile));
    }
}
