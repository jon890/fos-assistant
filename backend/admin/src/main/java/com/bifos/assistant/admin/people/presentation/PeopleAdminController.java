package com.bifos.assistant.admin.people.presentation;

import com.bifos.assistant.admin.people.application.PersonQuotas;
import com.bifos.assistant.admin.people.presentation.PeopleAdminDtos.ChangeDailyQuotaRequest;
import com.bifos.assistant.people.application.PersonAccessService;
import com.bifos.assistant.people.application.PersonPurgePreview;
import com.bifos.assistant.people.application.PersonRegistrar;
import com.bifos.assistant.people.application.dto.PurgePreview;
import com.bifos.assistant.people.application.dto.PersonAccess;
import com.bifos.assistant.people.application.dto.PersonSnapshot;
import com.bifos.assistant.admin.people.presentation.PeopleAdminDtos.CreatePersonRequest;
import com.bifos.assistant.admin.people.presentation.PeopleAdminDtos.PersonView;
import com.bifos.assistant.admin.people.presentation.PeopleAdminDtos.UpdatePersonRequest;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 그룹에 사람을 더하고 목록을 보는 자리다.
 *
 * <p>{@code ADMIN} 만 부른다. 여기서 더한 사람은 아직 {@code app_user} 가 없고, 그 사람이 처음
 * 로그인할 때 사용자와 에이전트가 함께 생긴다.
 */
@RestController
@RequestMapping("/api/v1/admin/people")
@RequiredArgsConstructor
public class PeopleAdminController {

    private final PersonRegistrar registrar;
    private final CurrentUserProvider currentUser;
    private final PersonAccessService access;
    private final PersonPurgePreview purgePreview;
    private final PersonQuotas quotas;


    /** 허용 목록 전체를 준다. */
    @GetMapping
    public List<PersonView> list() {
        currentUser.requireAdmin();
        List<PersonAccess> people = access.list();
        Map<Long, DailyQuota> today = quotas.of(people);
        return people.stream()
            .map(person -> PersonView.of(person, today.get(person.person().id())))
            .toList();
    }


    @PostMapping
    public PersonView create(@Valid @RequestBody CreatePersonRequest request) {
        currentUser.requireAdmin();
        PersonSnapshot person = registrar.register(request.email(), request.displayName(), request.hermesProfile());
        // 방금 더한 사람은 아직 로그인하지 않았다. 사용자를 다시 뒤지지 않고 거짓으로 둔다.
        return PersonView.notJoined(person);
    }


    /**
     * 들어올 수 있는지를 올리고 내린다.
     *
     * <p>내려도 이미 만들어진 에이전트는 그대로 둔다. 그 사람이 남은 토큰으로 대화를 이어갈 수 있다는
     * 뜻이다. 막으려면 그 에이전트도 함께 내려야 한다. 사용자 JWT는 매 요청 허용 목록을 확인해 거절한다(ADR-059).
     */
    @PatchMapping("/{id}")
    public PersonView update(@PathVariable Long id, @Valid @RequestBody UpdatePersonRequest request) {
        currentUser.requireAdmin();
        PersonAccess result = access.setEnabled(id, request.enabled());
        return view(result);
    }


    /** 하루 한도를 바꾼다. 다음에 읽을 때부터 새 한도이고, 값이 비면 서버 설정의 기본값으로 되돌린다. */
    @PutMapping("/{id}/daily-quota")
    public PersonView changeDailyQuota(@PathVariable Long id, @Valid @RequestBody ChangeDailyQuotaRequest request) {
        currentUser.requireAdmin();
        PersonAccess result = quotas.change(id, request.limitMicros());
        return view(result);
    }


    /** 이 사람을 정리하면 지워지거나 넘어갈 데이터를 표마다 센다. 읽기만 하며 아무것도 지우지 않는다. */
    @GetMapping("/{id}/purge-preview")
    public PurgePreview purgePreview(@PathVariable Long id) {
        currentUser.requireAdmin();
        return purgePreview.preview(id);
    }


    /** 꺼진 사람에게 정리를 예약한다. 아무것도 지우지 않고, 이미 예약했으면 시각을 바꾸지 않는다. */
    @PostMapping("/{id}/purge-schedule")
    public PersonView schedulePurge(@PathVariable Long id) {
        currentUser.requireAdmin();
        PersonAccess result = access.schedulePurge(id);
        return view(result);
    }


    /** 정리 예약을 취소한다. */
    @DeleteMapping("/{id}/purge-schedule")
    public PersonView cancelPurge(@PathVariable Long id) {
        currentUser.requireAdmin();
        PersonAccess result = access.cancelPurge(id);
        return view(result);
    }


    private PersonView view(PersonAccess person) {
        return PersonView.of(person, quotas.of(List.of(person)).get(person.person().id()));
    }
}
