package com.bifos.assistant.quality.store.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 평가 DB 의 칸을 읽고 적는 모양이다. 평가 DB 의 저장소가 함께 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvalColumns {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 로컬과 테스트의 H2 는 글로 받은 JSON 을 문자열 값 하나로 담아 따옴표째 돌려준다. MySQL 은 적은 모양 그대로다. 비어 있으면 null 이다. */
    public static String json(ResultSet row, String column) throws SQLException {
        String text = row.getString(column);
        try {
            return text != null && text.startsWith("\"") ? JSON.readValue(text, String.class) : text;
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot read " + column, ex);
        }
    }


    /** 드라이버가 JVM 의 시간대로 바꾸지 않게 UTC 의 날짜와 시각으로 넘긴다. */
    public static LocalDateTime utc(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }


    public static Instant instant(ResultSet row, String column) throws SQLException {
        LocalDateTime at = row.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
