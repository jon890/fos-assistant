package com.bifos.assistant.admin.people.presentation;

import com.bifos.assistant.people.application.dto.PersonAccess;
import com.bifos.assistant.people.application.dto.PersonSnapshot;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 사람 관리 경로가 주고받는 모양이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PeopleAdminDtos {

    /**
     * 사람 하나를 더하는 요청이다.
     *
     * <p>{@code hermesProfile} 의 규칙은 {@code HermesProfileKeyStore} 의 {@code PROFILE_NAME} 과
     * 같다. 그 규칙을 통과하지 않은 이름은 key 파일 경로를 만들지 못해 profile 을 만들다 실패한다.
     * 여기서 먼저 거절해 반만 만들어진 것을 남기지 않는다.
     */
    public record CreatePersonRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(max = 100) String displayName,

        @NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{0,63}") String hermesProfile) {
    }

    /**
     * 관리 화면이 보는 한 사람이다.
     *
     * @param joined 그 메일 주소의 {@code app_user} 가 있는가. 로그인 완료 기록만 있고 일반 요청으로
     * 사용자와 기본 에이전트가 아직 만들어지지 않았으면 거짓이다
     * @param evaluation 배포 뒤 확인에 쓰는 평가 전용 사용자인가. 화면이 「평가용」 으로 표시한다
     * @param dailyQuota 오늘 공용 사용량과 하루 한도. 아직 들어온 적이 없으면 null 이다
     */
    public record PersonView(
        Long id,
        String email,
        String displayName,
        String hermesProfile,
        boolean enabled,
        boolean joined,
        Instant lastLoginAt,
        Instant lastConversationAt,
        Instant purgeScheduledAt,
        boolean evaluation,
        DailyQuotaView dailyQuota) {

        static PersonView of(PersonAccess access, DailyQuota quota) {
            return of(access.person(), access.joined(), access.lastConversationAt(), access.evaluation(), quota);
        }


        /** 방금 더해 아직 들어온 적이 없는 사람이다. */
        static PersonView notJoined(PersonSnapshot person) {
            return of(person, false, null, false, null);
        }


        private static PersonView of(
            PersonSnapshot person, boolean joined, Instant lastConversationAt, boolean evaluation, DailyQuota quota) {
            return new PersonView(
                person.id(),
                person.email(),
                person.displayName(),
                person.hermesProfile(),
                person.enabled(),
                joined,
                person.lastLoginAt(),
                lastConversationAt,
                person.purgeScheduledAt(),
                evaluation,
                quota == null ? null : DailyQuotaView.of(quota));
        }
    }

    /**
     * 한 사람이 오늘 공용 계정으로 쓴 금액과 하루 한도다. 금액은 백만분의 1달러 단위다.
     *
     * @param defaultLimit 관리자가 따로 정하지 않아 서버 설정의 기본값을 쓴다
     * @param unpricedCount 금액을 확인하지 못해 0원으로 센 실행과 하위 에이전트의 수
     */
    public record DailyQuotaView(long usedMicros, long limitMicros, boolean defaultLimit, long unpricedCount) {

        static DailyQuotaView of(DailyQuota quota) {
            return new DailyQuotaView(quota.usedMicros(), quota.limitMicros(), quota.defaultLimit(), quota.unpricedCount());
        }
    }

    /**
     * 하루 한도를 바꾸는 요청이다.
     *
     * @param limitMicros 백만분의 1달러 단위의 하루 한도. null 이면 서버 설정의 기본값으로 되돌린다
     */
    public record ChangeDailyQuotaRequest(@PositiveOrZero Long limitMicros) {
    }

    /** 들어올 수 있는지를 올리고 내린다. 행을 지우지 않는다. */
    public record UpdatePersonRequest(@NotNull Boolean enabled) {
    }
}
