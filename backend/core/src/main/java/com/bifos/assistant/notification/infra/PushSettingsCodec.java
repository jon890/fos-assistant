package com.bifos.assistant.notification.infra;

import com.bifos.assistant.notification.domain.QuietHours;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code app_user.push_settings} 의 JSON 글과 조용한 시간을 바꾼다(알림 설계 「저장」).
 *
 * <p>모양은 {@code {"version":1,"quiet":{"enabled","start","end"}}} 다. 칸이 비면 처음 값이다. 읽지 못하는 글도 처음 값으로 본다. 설정 하나를 읽지
 * 못했다고 알림을 만든 일까지 실패하지 않게 하려는 것이다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PushSettingsCodec {

    private static final int VERSION = 1;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final JsonMapper JSON = JsonMapper.builder().build();


    public static QuietHours decode(String value) {
        if (value == null || value.isBlank()) {
            return QuietHours.DEFAULT;
        }
        try {
            Stored stored = JSON.readValue(value, Stored.class);
            if (stored.version() == null || stored.version() != VERSION) {
                throw new IllegalArgumentException("unknown version");
            }
            StoredQuiet quiet = stored.quiet();
            return quiet == null
                ? QuietHours.DEFAULT
                : new QuietHours(quiet.enabled(), LocalTime.parse(quiet.start(), TIME), LocalTime.parse(quiet.end(), TIME));
        } catch (RuntimeException ex) {
            log.warn("push_settings 를 읽지 못해 처음 값을 쓴다 error={}", ex.getClass().getSimpleName());
            return QuietHours.DEFAULT;
        }
    }


    public static String encode(QuietHours quietHours) {
        return JSON.writeValueAsString(new Stored(VERSION,
            new StoredQuiet(quietHours.enabled(), TIME.format(quietHours.start()), TIME.format(quietHours.end()))));
    }


    private record Stored(Integer version, StoredQuiet quiet) {
    }

    private record StoredQuiet(boolean enabled, String start, String end) {
    }
}
