package com.bifos.assistant.memory.userprofile.application;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRelease;
import com.bifos.assistant.memory.userprofile.application.dto.UserProfileSnapshot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.repository.UserProfileRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Year;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 프로필을 읽고 고친다. 화면 API, 대화 도구, 지시문 구역, 알림 본문이 모두 이 클래스를 지난다. 규칙은
 * {@code docs/features/memory/user-profile/design.md} 의 「저장(PR1)」, 「칸과 검사(PR1)」, 「켜지는 때(PR1, PR2)」 가 갖는다.
 *
 * <p>모든 쓰기는 사용자 행을 잠그고 다시 읽은 뒤 칸 전체를 쓴다. 처음 나누기가 끝나지 않은 사용자(꺼진 사용자)의 프로필 쓰기는
 * {@code PROFILE_NOT_READY} 로 거절한다.
 *
 * <p>프로필 글은 사용자 데이터 key 로 암호화한다. KEK 가 없는 설치는 평문이다. 켜져 있는데 봉인하지 못하면 평문으로 내려 저장하지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserProfileService {

    private final UserProfileRepository repository;
    private final OwnedTextCipher cipher;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;
    private final MemoryHeldRelease heldRelease;


    /**
     * 잠그지 않고 지금 프로필과 진행 상태를 읽는다.
     *
     * @throws IllegalStateException 글이 깨졌거나 암호문을 풀지 못할 때
     */
    @Transactional(readOnly = true)
    public UserProfileSnapshot read(Long userId) {
        UserProfileProgress progress = UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null));
        return new UserProfileSnapshot(progress.active(), profileOf(userId), progress);
    }


    /** 진행 상태만 읽는다. 프로필 글을 풀지 않으므로 복호화 실패와 상관없이 온보딩 판정을 낸다. */
    @Transactional(readOnly = true)
    public UserProfileProgress progress(Long userId) {
        return UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null));
    }


    /** 그 사용자의 프로필이 켜졌는가. 진행 상태만 읽는다. 읽지 못하면 꺼진 것으로 본다. */
    @Transactional(readOnly = true)
    public boolean active(Long userId) {
        try {
            return UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null)).active();
        } catch (RuntimeException ex) {
            log.warn("사용자 프로필 진행 상태를 읽지 못해 꺼진 것으로 본다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 실행 지시문과 알림처럼 실패해도 막지 않을 읽기다. 꺼진 사용자, 깨진 글, 풀지 못한 암호문은 빈 값이다. 까닭은 식별자만 경고 로그로 남긴다.
     */
    @Transactional(readOnly = true)
    public Optional<UserProfileSnapshot> activeQuietly(Long userId) {
        try {
            UserProfileProgress progress = UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null));
            if (!progress.active()) {
                return Optional.empty();
            }
            return Optional.of(new UserProfileSnapshot(true, profileOf(userId), progress));
        } catch (RuntimeException ex) {
            log.warn("사용자 프로필을 읽지 못해 없는 것으로 본다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /**
     * 칸을 바꾼다. 값이 null 인 칸은 비운다. 바꾼 칸은 사용자가 정한 값({@code CONFIRMED})이 된다.
     *
     * @throws ApiException 꺼진 사용자면 {@code PROFILE_NOT_READY}, 값이 어긋나면 {@code VALIDATION_FAILED}, 봉인하지 못하면
     * {@code MEMORY_ENCRYPTION_UNAVAILABLE}
     */
    @Transactional
    public UserProfileSnapshot change(Long userId, Map<UserProfileField, Object> changes) {
        return change(userId, current -> changes);
    }


    /**
     * 화면이 본 값과 지금 값을 잠금 안에서 비교한 뒤 칸을 바꾼다. 「내 프로필」 은 칸 전체를 보내므로, 화면을 연 뒤 대화가 기념일을 더했는데
     * 옛 화면 값으로 저장하면 새 기념일이 사라진다(rule-68). 다르면 아무 칸도 바꾸지 않는다.
     *
     * @param expected 화면이 본 칸 값이다. 키가 있는 칸만 비교하고 값 null 은 빈 칸이다
     * @throws ApiException 다르면 {@code PROFILE_FIELD_CHANGED}
     */
    @Transactional
    public UserProfileSnapshot change(Long userId, Map<UserProfileField, Object> changes, Map<UserProfileField, Object> expected) {
        return change(userId, current -> {
            for (Map.Entry<UserProfileField, Object> seen : expected.entrySet()) {
                Object now = current.slot(seen.getKey()).map(Slot::value).orElse(null);
                if (!Objects.equals(now, seen.getValue())) {
                    throw new ApiException(ErrorCode.PROFILE_FIELD_CHANGED,
                        "user profile " + seen.getKey().key() + " changed since it was read");
                }
            }
            return changes;
        });
    }


    /**
     * 잠근 뒤 다시 읽은 지금 프로필로 바꿀 칸을 만든다. 일부 키만 주는 대화 도구가 다른 요청이 그 사이 저장한 값을 옛 값으로 덮지 않게 한다(rule-68).
     *
     * @param changesOf 지금 프로필을 받아 칸별 새 값을 낸다. 값이 null 인 칸은 비운다
     */
    @Transactional
    public UserProfileSnapshot change(Long userId, Function<UserProfile, Map<UserProfileField, Object>> changesOf) {
        UserProfileProgress progress = lockActive(userId);
        UserProfile profile = profileOf(userId);
        Map<UserProfileField, Object> changes = changesOf.apply(profile);
        int year = Year.now(clock.withZone(serviceTime.zone())).getValue();
        for (Map.Entry<UserProfileField, Object> change : changes.entrySet()) {
            Object value = UserProfileValues.check(change.getKey(), change.getValue(), year);
            resolve(userId, change.getKey(), profile.slot(change.getKey()));
            profile = profile.with(change.getKey(), value == null ? null : Slot.confirmed(value));
        }
        store(userId, profile);
        return new UserProfileSnapshot(true, profile, progress);
    }


    /**
     * 확인 전({@code PENDING}) 칸을 그 값으로 확인한다. 이미 확인한 칸이면 그대로 낸다.
     *
     * @throws ApiException 빈 칸이면 {@code PROFILE_FIELD_EMPTY}
     */
    @Transactional
    public UserProfileSnapshot confirm(Long userId, UserProfileField field) {
        UserProfileProgress progress = lockActive(userId);
        UserProfile profile = profileOf(userId);
        Slot slot = profile.slot(field)
            .orElseThrow(() -> new ApiException(ErrorCode.PROFILE_FIELD_EMPTY, "this profile field is empty"));
        if (slot.state() == SlotState.PENDING) {
            resolve(userId, field, Optional.of(slot));
            profile = profile.with(field, Slot.confirmed(slot.value()));
            store(userId, profile);
        }
        return new UserProfileSnapshot(true, profile, progress);
    }


    /**
     * 진행 상태를 잠그고 바꾼다. 꺼진 사용자도 바꾼다. 꺼짐 판정은 부르는 쪽이 한다.
     *
     * @return 바꾼 뒤의 진행 상태
     */
    @Transactional
    public UserProfileProgress updateProgress(Long userId, UnaryOperator<UserProfileProgress> update) {
        lock(userId);
        UserProfileProgress current = UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null));
        UserProfileProgress next = update.apply(current);
        if (!next.equals(current)) {
            repository.storeProgress(userId, UserProfileCodec.encodeProgress(next));
        }
        return next;
    }


    /**
     * 평가 전용 사용자의 프로필과 진행 상태를 켜진 빈 상태로 되돌리고 준비 값을 적는다. 품질 묶음의 문항 앞뒤에 평가 실행기만 부른다
     * (docs/features/admin/agent-quality/design.md 의 「묶음 파일」 의 {@code setup.userProfile}). 기억과 그 가림은 건드리지 않는다.
     *
     * @param skipped 건너뛴 온보딩 단계
     * @param asked 이미 물어본 칸
     * @param values 사용자가 정한 값({@code CONFIRMED})으로 적을 칸. 없는 칸은 빈 칸이다
     * @throws com.bifos.assistant.memory.userprofile.domain.UserProfileRejectedException 값이 칸 검사를 지나지 못할 때
     */
    @Transactional
    public void resetForEvaluation(Long userId, List<String> skipped, List<String> asked, Map<UserProfileField, Object> values) {
        lock(userId);
        int year = Year.now(clock.withZone(serviceTime.zone())).getValue();
        UserProfile profile = UserProfile.empty();
        for (Map.Entry<UserProfileField, Object> value : values.entrySet()) {
            Object checked = UserProfileValues.check(value.getKey(), value.getValue(), year);
            profile = profile.with(value.getKey(), checked == null ? null : Slot.confirmed(checked));
        }
        store(userId, profile);
        UserProfileProgress progress = new UserProfileProgress(
            new UserProfileProgress.Seed(UserProfileProgress.SEED_DONE, 0, null),
            new UserProfileProgress.Onboarding(List.of(), skipped, 0, List.of()),
            asked);
        repository.storeProgress(userId, UserProfileCodec.encodeProgress(progress));
    }


    /**
     * 확인 전({@code PENDING}) 칸을 확인하거나 고치거나 비우면 그 칸 조각을 기억에서 지운다(설계 「확인과 고침, 지우기, 건너뛰기(PR2)」). 사용자 행을 잠근 뒤
     * 부른다. 확인한 칸과 빈 칸은 기억을 건드리지 않는다. 지운 조각은 되살리지 않는다(스펙 DECISION14).
     */
    private void resolve(Long userId, UserProfileField field, Optional<Slot> before) {
        if (before.isEmpty() || before.get().state() != SlotState.PENDING || before.get().memoryIds().isEmpty()) {
            return;
        }
        heldRelease.release(userId, before.get().memoryIds(), field.key());
    }


    private UserProfileProgress lockActive(Long userId) {
        lock(userId);
        UserProfileProgress progress = UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null));
        if (!progress.active()) {
            throw new ApiException(ErrorCode.PROFILE_NOT_READY, "the user profile is not ready yet");
        }
        return progress;
    }


    /** 사용자 행을 잠근다. 처음 나누기의 적기도 이 잠금 다음 기억 줄을 잠근다. */
    void lock(Long userId) {
        if (repository.lockUser(userId).isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "the user does not exist");
        }
    }


    /** 잠그지 않고 프로필 글을 푼다. 쓰는 쪽은 먼저 {@link #lock} 을 부른다. */
    UserProfile profileOf(Long userId) {
        String stored = repository.findText(userId).orElse(null);
        if (stored == null) {
            return UserProfile.empty();
        }
        Optional<Long> keyId = repository.findKeyId(userId);
        if (keyId.isEmpty()) {
            return UserProfileCodec.decodeProfile(stored);
        }
        String plain = cipher.open(keyId.get(), KeyOwner.user(userId), aad(userId), stored)
            .orElseThrow(() -> new IllegalStateException("user_profile_text cannot be opened"));
        return UserProfileCodec.decodeProfile(plain);
    }


    /** 프로필 글을 봉인해 쓴다. 부르는 쪽이 사용자 행을 잠갔다. */
    void store(Long userId, UserProfile profile) {
        String plain = UserProfileCodec.encodeProfile(profile);
        if (plain == null || !cipher.enabled()) {
            repository.storeText(userId, plain, null);
            return;
        }
        SealedText sealed;
        try {
            sealed = cipher.seal(KeyOwner.user(userId), aad(userId), plain)
                .orElseThrow(() -> new IllegalStateException("encryption is off"));
        } catch (IllegalStateException ex) {
            log.warn("사용자 프로필을 감싸지 못해 저장하지 않는다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the user profile cannot be sealed now");
        }
        repository.storeText(userId, sealed.content(), sealed.keyId());
    }


    /** 암호문의 AAD 다. 다른 사용자의 줄로 옮긴 암호문은 풀리지 않는다. */
    static String aad(Long userId) {
        return "app_user:" + userId + ":user_profile:user:" + userId;
    }
}
