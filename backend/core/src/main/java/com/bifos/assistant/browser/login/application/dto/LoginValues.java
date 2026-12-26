package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사람이 로그인 카드에 넣은 칸의 UTF-8 바이트다. 칸 이름은 {@code username}, {@code password}, {@code code}, {@code answer}(보안 질문의 답),
 * {@code captcha}(그림 글자)다. 인증번호와 답, 그림 글자는 제출하는 데 한 번 쓰고 저장 후보에 넣지 않는다(설계 DECISION51). 글로 만들지 않고 바이트로만
 * 건네고, 브라우저 서비스에 보낼 봉인 요청을 만들 때만 문자 배열로 바꾼다(스펙 REQ7).
 *
 * <p>{@link #toString()} 은 값을 내지 않는다. 다 쓴 쪽이 {@link #wipe()} 로 지운다.
 */
public final class LoginValues {

    /** 칸 하나의 UTF-8 바이트 상한이다. 저장 상한과 같다. */
    public static final int MAX_VALUE_BYTES = 512;
    /** 카드의 사이트 이름(도메인)의 바이트 상한이다. */
    private static final int MAX_SITE_BYTES = 253;
    private static final String SITE = "site";
    private static final Set<String> FIELDS = Set.of("username", "password", "code", "answer", "captcha");
    private static final Set<String> CARD_FIELDS = Set.of("username", "password", "code", "answer", "captcha", SITE);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, byte[]> values;
    /** 원격 화면 제출 감지가 값과 함께 받은 유지 선택의 켜짐이다. 서버가 켜 둔 선택이 없었으면 null 이다. 값 바이트와 섞지 않는다. */
    private final Boolean keep;
    /** 이 값을 받은 카드가 보이던 사이트다. 사이트에 넣는 값이 아니라 {@link #fields()} 에 들지 않는다. 알리지 않은 요청이면 null 이다. */
    private final String shownSite;
    /** 원격 화면 제출 감지가 값과 함께 받은 비밀번호 칸의 해시다. 같은 칸인지 견주기만 한다. 어느 칸인지 모르면 null 이다. */
    private final String passwordField;
    /** 원격 화면 제출 감지가 받은, 비밀번호를 낸 화면 주소와 칸의 해시다. 판단한 화면과 비교한다({@code LoginScreenDigest.passwordScreen}). 모르면 null 이다. */
    private final String passwordScreen;


    public LoginValues(Map<String, byte[]> values) {
        this(values, null, null, null, null);
    }


    private LoginValues(Map<String, byte[]> values, Boolean keep, String shownSite, String passwordField, String passwordScreen) {
        this.values = Map.copyOf(values);
        this.keep = keep;
        this.shownSite = shownSite;
        this.passwordField = passwordField;
        this.passwordScreen = passwordScreen;
    }


    /** 같은 값에 제출 감지가 받은 유지 선택의 켜짐을 붙인다. 값 바이트는 복사하지 않고 함께 쓴다. */
    public LoginValues withKeep(Boolean on) {
        return new LoginValues(values, on, shownSite, passwordField, passwordScreen);
    }


    /** 같은 값에 제출 감지가 받은 비밀번호 칸의 해시를 붙인다. 값 바이트는 복사하지 않고 함께 쓴다. */
    public LoginValues fromPasswordField(String field) {
        return new LoginValues(values, keep, shownSite, field, passwordScreen);
    }


    /** 같은 값에 제출 감지가 받은, 비밀번호를 낸 화면의 해시를 붙인다. 값 바이트는 복사하지 않고 함께 쓴다. */
    public LoginValues fromPasswordScreen(String screen) {
        return new LoginValues(values, keep, shownSite, passwordField, screen);
    }


    /** 같은 값에 그 값을 받은 카드의 사이트를 붙인다. 값 바이트는 복사하지 않고 함께 쓴다. */
    public LoginValues shownOn(String site) {
        return new LoginValues(values, keep, site, passwordField, passwordScreen);
    }


    /** 이 값에 {@code more} 의 칸을 더한 값이다. 바이트는 복사하지 않고 함께 쓰고, 겹치는 칸은 이 값을 둔다. 유지 선택의 켜짐은 이 값의 것이다. */
    public LoginValues plus(LoginValues more) {
        Map<String, byte[]> joined = new HashMap<>(more.values);
        joined.putAll(values);
        return new LoginValues(joined, keep, shownSite, passwordField, passwordScreen);
    }


    /** 이 값을 받은 카드가 보이던 사이트다. 앞 버전의 웹처럼 알리지 않은 요청이면 빈 값이다. */
    public Optional<String> shownSite() {
        return Optional.ofNullable(shownSite);
    }


    /** 제출 감지가 받은 비밀번호 칸의 해시다. 어느 칸인지 모르면 빈 값이다. */
    public Optional<String> passwordField() {
        return Optional.ofNullable(passwordField);
    }


    /** 비밀번호를 낸 화면 주소와 칸의 해시다. 원격 화면에서 받은 값이 아니면 빈 값이다. */
    public Optional<String> passwordScreen() {
        return Optional.ofNullable(passwordScreen);
    }


    /** 값을 읽지 못한 비밀번호 칸의 제출이다. 값은 없다. */
    public static LoginValues unread() {
        return new LoginValues(Map.of());
    }


    /** 제출할 때 서버가 켜 둔 유지 선택이 켜져 있었는지다. 그런 선택이 없었으면 빈 값이다. */
    public Optional<Boolean> keep() {
        return Optional.ofNullable(keep);
    }


    /**
     * 카드 API 본문을 읽는다. {@link #read} 의 칸에 카드가 보이던 사이트({@code site})를 더 받는다.
     *
     * @throws ApiException 모양이 틀리면 {@code VALIDATION_FAILED}
     */
    public static LoginValues readCard(byte[] body) {
        Map<String, byte[]> read = parse(body, CARD_FIELDS, MAX_VALUE_BYTES);
        byte[] site = read.remove(SITE);
        if (site == null) {
            return new LoginValues(read);
        }
        if (site.length == 0 || site.length > MAX_SITE_BYTES) {
            read.values().forEach(value -> Arrays.fill(value, (byte)0));
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login card body is invalid");
        }
        return new LoginValues(read).shownOn(new String(site, StandardCharsets.UTF_8));
    }


    /**
     * 값 본문({@code {username?, password?, code?, answer?, captcha?}}, UTF-8 JSON)에서 칸을 바이트로 꺼낸다. 글({@link String})을 만들지 않는다. 모르는 칸,
     * 글이 아닌 값, 같은 칸 두 번, 상한을 넘는 값은 거절한다. 오류 메시지에 본문 조각을 넣지 않는다.
     *
     * @throws ApiException 모양이 틀리면 {@code VALIDATION_FAILED}
     */
    public static LoginValues read(byte[] body) {
        return new LoginValues(parse(body, FIELDS, MAX_VALUE_BYTES));
    }


    /**
     * 카드 본문의 글 칸을 바이트로 꺼낸다. 받는 칸({@code fields})과 칸 하나의 바이트 상한({@code max})만 다른 카드(간편인증)도 같은 길로 읽는다.
     *
     * @throws ApiException 모양이 틀리면 {@code VALIDATION_FAILED}
     */
    static Map<String, byte[]> parse(byte[] body, Set<String> fields, int max) {
        Map<String, byte[]> read = new HashMap<>();
        try (JsonParser parser = JSON.createParser(body)) {
            require(parser.nextToken() == JsonToken.START_OBJECT);
            JsonToken token;
            while ((token = parser.nextToken()) == JsonToken.PROPERTY_NAME) {
                String field = parser.currentName();
                require(fields.contains(field) && !read.containsKey(field) && parser.nextToken() == JsonToken.VALUE_STRING);
                read.put(field, utf8(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength(), max));
            }
            require(token == JsonToken.END_OBJECT && parser.nextToken() == null);
            return read;
        } catch (JacksonException | CharacterCodingException | ApiException ex) {
            read.values().forEach(value -> Arrays.fill(value, (byte)0));
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login card body is invalid");
        }
    }


    private static byte[] utf8(char[] chars, int offset, int length, int max) throws CharacterCodingException {
        ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(chars, offset, length));
        byte[] value = new byte[encoded.remaining()];
        encoded.get(value);
        if (encoded.hasArray()) {
            Arrays.fill(encoded.array(), (byte)0);
        }
        if (value.length > max) {
            Arrays.fill(value, (byte)0);
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login card value is too long");
        }
        return value;
    }


    private static void require(boolean condition) {
        if (!condition) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "login card body is invalid");
        }
    }


    /** 그 칸의 값이다. 넣지 않은 칸은 빈 값이다. */
    public Optional<byte[]> get(String field) {
        return Optional.ofNullable(values.get(field)).filter(value -> value.length > 0);
    }


    /** 넣은 칸 이름이다. */
    public Set<String> fields() {
        return values.keySet();
    }


    /** 모든 값을 0 으로 덮는다. */
    public void wipe() {
        values.values().forEach(value -> Arrays.fill(value, (byte)0));
    }


    @Override
    public String toString() {
        return "LoginValues[값 숨김]";
    }
}
