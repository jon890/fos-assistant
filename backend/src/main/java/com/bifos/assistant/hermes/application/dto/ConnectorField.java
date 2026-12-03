package com.bifos.assistant.hermes.application.dto;

/**
 * 커넥터 manifest 의 입력 칸 하나다.
 *
 * <p>{@code env} 는 그 칸 값을 쓸 profile 환경 변수 이름이다. Control Plane 의 응답에는 담지 않는다.
 *
 * @param pattern 값의 형식. 없으면 null
 * @param options 선택지 칸이면 선택지를 읽는 방법. 아니면 null
 * @param guide 값을 만드는 방법. 선언하지 않았거나 모양이 틀렸으면 null
 */
public record ConnectorField(
    String key,
    String env,
    String label,
    String description,
    boolean secret,
    boolean required,
    String pattern,
    ConnectorFieldOptions options,
    ConnectorFieldGuide guide) {

    /** 만드는 방법이 없는 칸이다. */
    public ConnectorField(
        String key, String env, String label, String description, boolean secret, boolean required, String pattern,
        ConnectorFieldOptions options) {
        this(key, env, label, description, secret, required, pattern, options, null);
    }
}
