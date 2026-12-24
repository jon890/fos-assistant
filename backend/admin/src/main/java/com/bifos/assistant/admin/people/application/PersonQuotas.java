package com.bifos.assistant.admin.people.application;

import com.bifos.assistant.people.application.PersonAccessService;
import com.bifos.assistant.people.application.dto.PersonAccess;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 허용 목록의 사람마다 오늘 공용 사용량과 하루 한도를 붙이고, 관리자가 정한 한도를 적는다. */
@Service
@RequiredArgsConstructor
public class PersonQuotas {

    private final PersonAccessService access;
    private final DailyQuotaService quotas;


    /** 사람 번호마다 오늘 값이다. 아직 들어온 적이 없는 사람은 빠진다. */
    @Transactional(readOnly = true)
    public Map<Long, DailyQuota> of(Collection<PersonAccess> people) {
        Map<Long, DailyQuota> byUser = quotas.today(people.stream().flatMap(person -> person.userIds().stream()).toList());
        Map<Long, DailyQuota> byPerson = new HashMap<>();
        for (PersonAccess person : people) {
            merged(person.userIds().stream().map(byUser::get).filter(Objects::nonNull).toList())
                .ifPresent(quota -> byPerson.put(person.person().id(), quota));
        }
        return byPerson;
    }


    /**
     * 사람의 하루 한도를 바꾼다.
     *
     * @param limitMicros 0 이상. null 이면 서버 설정의 기본값으로 되돌린다
     * @throws ApiException 그 사람이 없으면 PERSON_NOT_FOUND, 아직 들어온 적이 없으면 VALIDATION_FAILED
     */
    @Transactional
    public PersonAccess change(Long personId, Long limitMicros) {
        PersonAccess person = access.get(personId);
        if (person.userIds().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this person has not signed in yet");
        }
        person.userIds().forEach(userId -> quotas.changeLimit(userId, limitMicros));
        return person;
    }


    /** 주소의 대소문자만 다른 옛 사용자가 함께 있으면 쓴 금액을 더한다. 한도는 바꿀 때 모두 같은 값으로 적는다. */
    private static Optional<DailyQuota> merged(List<DailyQuota> found) {
        return found.stream().reduce((left, right) -> new DailyQuota(
            left.usedMicros() + right.usedMicros(), left.limitMicros(), left.defaultLimit(),
            left.unpricedCount() + right.unpricedCount(), left.resetsAt()));
    }
}
