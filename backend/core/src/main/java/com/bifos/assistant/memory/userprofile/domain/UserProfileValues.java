package com.bifos.assistant.memory.userprofile.domain;

import com.bifos.assistant.memory.userprofile.domain.UserProfile.Anniversary;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.MonthDay;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import java.time.Month;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 프로필 칸의 검사다. 화면 API, 대화 도구, 처음 나누기 결과가 모두 이 한 곳을 지난다. 상한은 {@code docs/features/memory/user-profile/design.md} 의
 * 「칸과 검사(PR1)」 표가 갖고, 칸 상한이 지시문 구역의 상한(1,000자)을 지킨다.
 *
 * <p>글은 앞뒤 공백을 떼고 센다. 빈 글은 그 값이 없는 것으로 본다. 어긋나면 {@link UserProfileRejectedException} 이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserProfileValues {

    public static final int NAME_MAX = 20;
    public static final int REGION_MAX = 30;
    public static final int ANNIVERSARY_NAME_MAX = 15;
    public static final int ANNIVERSARY_COUNT_MAX = 10;
    public static final int WORK_MAX = 40;
    public static final int YEAR_MIN = 1900;

    /** 화면이 보일 칸 상한이다. */
    public static final Map<String, Integer> LIMITS = Map.of(
        "name", NAME_MAX,
        "region", REGION_MAX,
        "anniversaryName", ANNIVERSARY_NAME_MAX,
        "anniversaries", ANNIVERSARY_COUNT_MAX,
        "job", WORK_MAX,
        "company", WORK_MAX);


    /**
     * 칸 하나의 값을 검사하고 다듬은 값을 낸다. 빈 값(모든 부분이 비었음)이면 null 이고 그 칸을 비운다는 뜻이다.
     *
     * @param currentYear 기념일 연도의 상한
     */
    public static Object check(UserProfileField field, Object value, int currentYear) {
        if (value == null) {
            return null;
        }
        return switch (field) {
            case NAME -> name((String)value);
            case TONE -> tone((Tone)value);
            case PLACE -> place((Place)value);
            case DATES -> dates((Dates)value, currentYear);
            case WORK -> work((Work)value);
        };
    }


    static String name(String value) {
        String name = text(value);
        if (name == null) {
            return null;
        }
        if (name.contains("\n") || name.contains("\r")) {
            throw new UserProfileRejectedException(UserProfileField.NAME, "NAME_LINE_BREAK");
        }
        if (length(name) > NAME_MAX) {
            throw new UserProfileRejectedException(UserProfileField.NAME, "NAME_TOO_LONG");
        }
        return name;
    }


    static Tone tone(Tone value) {
        return value.formality() == null && value.length() == null ? null : value;
    }


    static Place place(Place value) {
        String region = text(value.region());
        String timezone = text(value.timezone());
        if (region != null && length(region) > REGION_MAX) {
            throw new UserProfileRejectedException(UserProfileField.PLACE, "REGION_TOO_LONG");
        }
        if (timezone != null && !ZoneId.getAvailableZoneIds().contains(timezone)) {
            throw new UserProfileRejectedException(UserProfileField.PLACE, "TIMEZONE_UNKNOWN");
        }
        return region == null && timezone == null ? null : new Place(region, timezone);
    }


    static Dates dates(Dates value, int currentYear) {
        MonthDay birthday = value.birthday();
        if (birthday != null && !validDay(birthday.month(), birthday.day())) {
            throw new UserProfileRejectedException(UserProfileField.DATES, "DATE_INVALID");
        }
        if (value.anniversaries().size() > ANNIVERSARY_COUNT_MAX) {
            throw new UserProfileRejectedException(UserProfileField.DATES, "ANNIVERSARY_LIMIT");
        }
        Set<String> names = new HashSet<>();
        List<Anniversary> anniversaries = new ArrayList<>();
        for (Anniversary anniversary : value.anniversaries()) {
            String name = text(anniversary.name());
            if (name == null) {
                throw new UserProfileRejectedException(UserProfileField.DATES, "ANNIVERSARY_NAME_EMPTY");
            }
            if (length(name) > ANNIVERSARY_NAME_MAX) {
                throw new UserProfileRejectedException(UserProfileField.DATES, "ANNIVERSARY_NAME_TOO_LONG");
            }
            if (!names.add(name)) {
                throw new UserProfileRejectedException(UserProfileField.DATES, "ANNIVERSARY_NAME_DUPLICATE");
            }
            if (!validDay(anniversary.month(), anniversary.day())) {
                throw new UserProfileRejectedException(UserProfileField.DATES, "DATE_INVALID");
            }
            Integer year = anniversary.year();
            if (year != null && (year < YEAR_MIN || year > currentYear)) {
                throw new UserProfileRejectedException(UserProfileField.DATES, "YEAR_INVALID");
            }
            anniversaries.add(new Anniversary(name, anniversary.month(), anniversary.day(), year));
        }
        return birthday == null && anniversaries.isEmpty() ? null : new Dates(birthday, anniversaries);
    }


    static Work work(Work value) {
        String job = text(value.job());
        String company = text(value.company());
        if (job != null && length(job) > WORK_MAX) {
            throw new UserProfileRejectedException(UserProfileField.WORK, "JOB_TOO_LONG");
        }
        if (company != null && length(company) > WORK_MAX) {
            throw new UserProfileRejectedException(UserProfileField.WORK, "COMPANY_TOO_LONG");
        }
        return job == null && company == null ? null : new Work(job, company);
    }


    /** 그 달에 있는 날인가. 2월 29일은 받는다. */
    private static boolean validDay(int month, int day) {
        return month >= 1 && month <= 12 && day >= 1 && day <= Month.of(month).maxLength();
    }


    private static String text(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }


    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }
}
