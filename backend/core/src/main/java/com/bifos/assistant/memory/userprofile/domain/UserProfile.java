package com.bifos.assistant.memory.userprofile.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 한 사용자의 프로필 다섯 칸이다. 칸이 없으면 빈 칸이다. 모양은 {@code docs/features/memory/user-profile/design.md} 의 「저장(PR1)」 이 갖는다.
 *
 * <p>값은 {@link UserProfileValues} 의 검사를 지난 것만 담는다. 칸의 값 타입은 {@link UserProfileField} 마다 정해져 있다.
 */
public record UserProfile(Map<UserProfileField, Slot> slots) {

    public UserProfile {
        EnumMap<UserProfileField, Slot> copy = new EnumMap<>(UserProfileField.class);
        copy.putAll(slots);
        slots = Collections.unmodifiableMap(copy);
    }


    public static UserProfile empty() {
        return new UserProfile(Map.of());
    }


    public Optional<Slot> slot(UserProfileField field) {
        return Optional.ofNullable(slots.get(field));
    }


    /** 칸의 값이다. 빈 칸이면 빈 값이다. */
    public <T> Optional<T> value(UserProfileField field, Class<T> type) {
        return slot(field).map(Slot::value).map(type::cast);
    }


    /** 칸 하나를 바꾼 새 프로필이다. {@code slot} 이 null 이면 그 칸을 비운다. */
    public UserProfile with(UserProfileField field, Slot slot) {
        EnumMap<UserProfileField, Slot> copy = new EnumMap<>(UserProfileField.class);
        copy.putAll(slots);
        if (slot == null) {
            copy.remove(field);
        } else {
            copy.put(field, slot);
        }
        return new UserProfile(copy);
    }


    /** 칸의 상태다. 빈 칸이면 {@code EMPTY} 다. */
    public String stateOf(UserProfileField field) {
        return slot(field).map(slot -> slot.state().name()).orElse("EMPTY");
    }


    /** 칸의 상태다. 빈 칸은 상태가 없다. */
    public enum SlotState {
        /** 사용자가 정했다. */
        CONFIRMED,
        /** 기억에서 미리 채웠고 아직 확인하지 않았다. */
        PENDING
    }

    /**
     * 칸 하나의 값과 상태다.
     *
     * @param value 칸의 값. {@link UserProfileField#NAME} 은 글, 나머지는 이 파일의 record 다
     * @param memoryIds 그 칸 조각이 있는 기억 번호. {@code PENDING} 만 갖는다
     * @param sourceUpdatedAt 값을 가져온 기억의 갱신 시각. {@code PENDING} 만 갖는다
     */
    public record Slot(Object value, SlotState state, List<Long> memoryIds, Instant sourceUpdatedAt) {

        public Slot {
            memoryIds = memoryIds == null ? List.of() : List.copyOf(memoryIds);
        }


        /** 사용자가 정한 값이다. */
        public static Slot confirmed(Object value) {
            return new Slot(value, SlotState.CONFIRMED, List.of(), null);
        }
    }

    /** 말투다. 둘 다 비어도 되고 따로 정한다. */
    public record Tone(Formality formality, Length length) {
    }

    /** 존댓말과 반말이다. */
    public enum Formality {
        POLITE,
        CASUAL
    }

    /** 답의 길이 선호다. */
    public enum Length {
        SHORT,
        DETAILED
    }

    /** 사는 지역과 시간대다. 둘 중 하나만 있어도 된다. 시간대는 IANA 이름이고 적기만 한다(스펙 REQ10). */
    public record Place(String region, String timezone) {
    }

    /** 생일과 기념일이다. */
    public record Dates(MonthDay birthday, List<Anniversary> anniversaries) {

        public Dates {
            anniversaries = anniversaries == null ? List.of() : List.copyOf(anniversaries);
        }
    }

    /** 달과 날이다. 2월 29일을 받는다. */
    public record MonthDay(int month, int day) {
    }

    /** 기념일 하나다. 연도는 없어도 된다. */
    public record Anniversary(String name, int month, int day, Integer year) {
    }

    /** 직업과 회사다. 둘 중 하나만 있어도 된다. */
    public record Work(String job, String company) {
    }
}
