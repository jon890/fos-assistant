package com.bifos.assistant.notification.application;

import com.bifos.assistant.notification.application.dto.QuietHoursChanged;
import com.bifos.assistant.notification.domain.QuietHours;
import com.bifos.assistant.notification.infra.PushSettingsCodec;
import com.bifos.assistant.notification.infra.repository.PushSettingsRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.time.LocalTime;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자마다 정한 조용한 시간을 읽고 바꾼다(알림 스펙 REQ11, REQ12). 알림을 보내거나 미루는 곳은 모두 여기에 묻는다. 시각은 서비스 시간대로 해석한다.
 */
@Service
@RequiredArgsConstructor
public class QuietHoursService {

    private static final String TIME_PATTERN = "(?:[01]\\d|2[0-3]):[0-5]\\d";

    private final PushSettingsRepository settings;
    private final ServiceTimeProperties serviceTime;
    private final ApplicationEventPublisher events;


    /** 그 사용자의 조용한 시간이다. 정하지 않았으면 처음 값이다. */
    @Transactional(readOnly = true)
    public QuietHours of(Long userId) {
        return PushSettingsCodec.decode(settings.findSettingsJson(userId).orElse(null));
    }


    /** 그 시각이 그 사용자의 조용한 시간인가. */
    @Transactional(readOnly = true)
    public boolean quiet(Long userId, Instant now) {
        return of(userId).quietAt(now, serviceTime.zone());
    }


    /** 그 사용자에게 알림을 보내도 되는 때다. 조용한 시간이면 끝나는 때, 아니면 {@code now} 다. */
    @Transactional(readOnly = true)
    public Instant endAfter(Long userId, Instant now) {
        return of(userId).endAfter(now, serviceTime.zone());
    }


    /**
     * 내 조용한 시간을 바꾼다. 커밋한 뒤 {@link QuietHoursChanged} 를 받은 쪽이 미룬 알림을 새 설정에 맞춘다.
     *
     * @param start 서비스 시간대의 {@code HH:mm}
     * @param end 서비스 시간대의 {@code HH:mm}. 켤 때는 시작과 달라야 한다
     * @throws ApiException {@code VALIDATION_FAILED}. 시각을 읽지 못했거나 켜면서 시작과 끝이 같을 때
     */
    @Transactional
    public QuietHours change(CurrentUser user, boolean enabled, String start, String end) {
        LocalTime from = parse("start", start);
        LocalTime until = parse("end", end);
        if (enabled && from.equals(until)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "quiet hours start and end must differ");
        }
        QuietHours next = new QuietHours(enabled, from, until);
        if (settings.storeSettings(user.id(), PushSettingsCodec.encode(next)) == 0) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "the requesting user no longer exists");
        }
        events.publishEvent(new QuietHoursChanged(user.id()));
        return next;
    }


    private static LocalTime parse(String field, String time) {
        if (time == null || !time.matches(TIME_PATTERN)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, field + " must use HH:mm");
        }
        return LocalTime.parse(time);
    }
}
