package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ToolDetailRedactorTest {
    private static final String FIRST_ID = "12345678-1234-5678-9012-123456789abc";
    private static final String SECOND_ID = "abcdef01-1234-5678-9012-123456789abc";
    private final JsonMapper mapper = JsonMapper.builder().build();


    @Test
    @DisplayName("중첩 JSON과 배열의 비밀 키는 값의 모양이나 타입과 관계없이 가린다")
    void redactsNestedSecretFieldsRegardlessOfValueShape() {
        String detail = """
                {"token":"short","nested":[{"API_KEY":"tiny","refresh_token":123,
                "private-key":{"value":"nested"},"credentials":["one","two"],
                "clientSecret":"short"}],"price":12000,"date":"2026-10-01"}
                """;

        JsonNode redacted = mapper.readTree(ToolDetailRedactor.redact(detail, false));

        assertThat(redacted.path("token").asText()).isEqualTo("[가림]");
        for (String key : new String[] {"API_KEY", "refresh_token", "private-key", "credentials", "clientSecret"}) {
            assertThat(redacted.path("nested").get(0).path(key).asText()).isEqualTo("[가림]");
        }
        assertThat(redacted.path("price").asInt()).isEqualTo(12000);
        assertThat(redacted.path("date").asText()).isEqualTo("2026-10-01");
    }


    @Test
    @DisplayName("같은 설명 안에서 UUID의 대소문자를 통일하고 다른 UUID는 구분한다")
    void replacesRepeatedUuidWithSameLabelAndDifferentUuidWithDifferentLabel() {
        String detail = FIRST_ID + " " + FIRST_ID.toUpperCase() + " " + SECOND_ID;

        assertThat(ToolDetailRedactor.redact(detail, false)).isEqualTo("[항목 1] [항목 1] [항목 2]");
        assertThat(ToolDetailRedactor.redact(SECOND_ID, false)).isEqualTo("[항목 1]");
    }


    @Test
    @DisplayName("Bearer와 JWT와 알려진 토큰 접두를 일반 문장 안에서도 가린다")
    void redactsTokensInProse() {
        String detail = "Bearer abc sk-example ghp_example xoxb-example github_pat_example "
            + "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature";

        assertThat(ToolDetailRedactor.redact(detail, false)).isEqualTo("[가림] [가림] [가림] [가림] [가림] [가림]");
    }


    @Test
    @DisplayName("긴 hex와 base64 값은 가린다")
    void redactsLongHexAndBase64Values() {
        String detail = "0123456789abcdef0123456789abcdef " + "QWxhZGRpbjpvcGVuIHNlc2FtZVNlY3JldA==";

        assertThat(ToolDetailRedactor.redact(detail, false)).isEqualTo("[가림] [가림]");
    }


    @Test
    @DisplayName("GitHub 주소 경로의 커밋 해시는 실행 기록과 승인 카드에 남긴다")
    void preservesGithubCommitHashes() {
        for (String host : List.of("github.com", "raw.githubusercontent.com", "gist.github.com", "api.github.com")) {
            for (String sha : List.of("a1".repeat(20), "b2".repeat(32))) {
                String url = "https://" + host + "/owner/repo/" + sha;
                String readme = "![사용량](" + url + "/agent-usage.svg)";
                assertThat(ToolDetailRedactor.redact(readme, false)).isEqualTo(readme);
                assertThat(ToolDetailRedactor.hidesArguments(mapper.writeValueAsString(Map.of("body", readme))))
                    .isFalse();
                assertThat(ToolDetailRedactor.redact(url + "?view=1#image", false))
                    .isEqualTo(url + "?view=1#image");
            }
        }
    }


    @Test
    @DisplayName("커밋 해시와 같은 값이라도 비밀 키나 GitHub 경로 밖에 있으면 가린다")
    void hidesHexOutsideGithubCommitSegments() {
        String sha = "a1".repeat(20);
        String github = "https://github.com/owner/repo/" + sha;
        for (String detail : List.of(
            "https://github.com/owner/repo?token=" + sha,
            "https://github.com/owner/repo?ref=" + sha,
            "https://github.com/owner/repo#" + sha,
            "https://example.com/owner/repo/" + sha,
            "https://github.com.example.com/owner/repo/" + sha,
            "https://github.com@example.com/owner/repo/" + sha,
            "https://example.com/?ref=" + github,
            "https://example.com/?ref=(" + github + ")",
            github + ".svg",
            "token=" + sha,
            "token=" + github,
            "Bearer " + github)) {
            assertThat(ToolDetailRedactor.redact(detail, false)).as(detail).doesNotContain(sha);
        }
    }


    @Test
    @DisplayName("UUID 를 유지하는 승인 카드에서도 원문 주소의 경로 경계로 커밋 해시를 판정한다")
    void checksCommitSegmentBoundariesBeforeProcessingUuids() {
        String sha = "a1".repeat(20);
        String repo = "https://github.com/owner/" + FIRST_ID;
        String valid = mapper.writeValueAsString(Map.of("body", repo + "/" + sha));
        String invalid = mapper.writeValueAsString(Map.of("body", repo + "/" + sha + SECOND_ID));

        assertThat(ToolDetailRedactor.hidesArguments(valid)).isFalse();
        assertThat(ToolDetailRedactor.hidesArguments(invalid)).isTrue();
    }


    @Test
    @DisplayName("GitHub 커밋 해시가 섞인 글에서 JWT 와 뒤따르는 토큰을 원래 위치에서 가린다")
    void redactsJwtAndFollowingTokensNearGithubCommitHash() {
        String sha = "a1".repeat(20);
        String url = "https://api.github.com/owner/repo/" + sha;
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature";
        String detail = jwt + " " + url + "?ref=" + jwt + " ghp_example 끝";
        String expected = "[가림] " + url + "?ref=[가림] [가림] 끝";

        assertThat(ToolDetailRedactor.redact(detail, false)).isEqualTo(expected);
        assertThat(ToolDetailRedactor.redactArguments(mapper.writeValueAsString(Map.of("body", detail))))
            .isEqualTo(mapper.writeValueAsString(Map.of("body", expected)));
    }


    @Test
    @DisplayName("일반 문장의 비밀 키와 따옴표로 감싼 값도 가린다")
    void redactsSecretAssignmentsInProse() {
        assertThat(ToolDetailRedactor.redact("실행 password='two words' api_key=short; scope=notes", false))
            .isEqualTo("실행 password=[가림] api_key=[가림]; scope=notes");
    }


    @Test
    @DisplayName("Authorization 헤더와 여러 xox 계열의 짧은 비밀값도 가린다")
    void redactsAuthorizationHeaderAndOtherSlackTokenPrefixes() {
        assertThat(ToolDetailRedactor.redact("Authorization: Bearer short-secret", false))
            .doesNotContain("short-secret");
        assertThat(ToolDetailRedactor.redact("Authorization: Basic short-secret\nstatus=ok", false))
            .isEqualTo("Authorization: [가림]\nstatus=ok");
        assertThat(ToolDetailRedactor.redact("Cookie: first=tiny; second=short-secret", false))
            .doesNotContain("tiny", "short-secret");
        assertThat(ToolDetailRedactor.redact("xoxc-shortvalue xoxe-shortvalue", false))
            .isEqualTo("[가림] [가림]");
    }


    @Test
    @DisplayName("금액과 날짜와 짧은 식별자와 일반 문장은 보존한다")
    void preservesOrdinaryTextAndValues() {
        String detail = "금액 12,000원, 날짜 2026-10-01, 2026.10.01, www.example.com, id=abc-12, 오늘 날씨를 찾았다";

        assertThat(ToolDetailRedactor.redact(detail, false)).isEqualTo(detail);
        assertThat(ToolDetailRedactor.redact("2026-10-01/2026-10-31/2027-01-01", false))
            .isEqualTo("2026-10-01/2026-10-31/2027-01-01");
        assertThat(ToolDetailRedactor.redact(null, false)).isNull();
        assertThat(ToolDetailRedactor.redact("", false)).isEmpty();
    }


    @Test
    @DisplayName("가릴 것이 없는 인자는 공백과 키 순서와 글자 표기가 달라도 가려지는 것이 없다고 답한다")
    void argumentsWithoutSecretsHideNothingRegardlessOfSerialization() {
        String plain = "{\"to\":\"friend@example.com\",\"subject\":\"저녁 약속 🍜\","
            + "\"body\":\"안녕하세요.\\n\\\"내일\\\" 7시에 봬요 😀\\t끝\",\"count\":2,\"ratio\":1.50,\"tags\":[\"가\",\"나\"]}";
        String spaced = "{ \"subject\" : \"저녁 약속 🍜\",\n  \"to\": \"friend@example.com\", \"nested\": {\"b\": 1, \"a\": null} }";
        String escaped = "{\"body\":\"\\uc548\\ub155 \\ud83d\\ude00 a\\/b\"}";

        assertThat(ToolDetailRedactor.hidesArguments(plain))
            .as("한글, 이모지, 줄바꿈, 따옴표")
            .isFalse();
        assertThat(ToolDetailRedactor.hidesArguments(spaced)).as("공백과 키 순서").isFalse();
        assertThat(ToolDetailRedactor.hidesArguments(escaped)).as("\\u 로 적은 글자").isFalse();
        assertThat(ToolDetailRedactor.hidesArguments("{}")).isFalse();
        assertThat(ToolDetailRedactor.hidesArguments("본문만 있는 글")).isFalse();
        assertThat(ToolDetailRedactor.hidesArguments(null)).isFalse();
    }


    @Test
    @DisplayName("가려지는 글이 하나라도 있거나 JSON 으로 읽히지 않는 인자는 가려지는 것이 있다고 답한다")
    void argumentsWithSecretsHideSomething() {
        String token = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVowMTIzNDU2Nzg5";

        assertThat(ToolDetailRedactor.hidesArguments("{\"body\":\"회의록입니다\\n" + token + "\"}"))
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"body\":\"안녕\",\"api_token\":\"abc\"}"))
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"body\":\"password=hunter2 예요\"}"))
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"body\":\"끝나지 않은 글")).isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("실행 password=hunter2")).isTrue();
    }


    @Test
    @DisplayName("식별자로 선언한 맨 위 칸의 식별자 모양 값은 길이로 가리지 않고 나머지 칸은 그대로 가린다")
    void declaredIdentifiersAreNotHiddenByLength() {
        String id = "ANe1BmhXxP8kq3Lr0sT9vUwYzA2bC4dE6fG8hJ";
        String token = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVowMTIzNDU2Nzg5";
        String args = "{\"filter_id\":\"" + id + "\",\"ids\":[\"" + id + "\",\"Label_1\"],\"body\":\"" + token
            + "\",\"nested\":{\"filter_id\":\"" + id + "\"}}";

        String redacted = ToolDetailRedactor.redactArguments(args, Set.of("filter_id", "ids"));

        assertThat(redacted)
            .isEqualTo("{\"filter_id\":\"" + id + "\",\"ids\":[\"" + id + "\",\"Label_1\"],"
                + "\"body\":\"[가림]\",\"nested\":{\"filter_id\":\"[가림]\"}}");
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":\"" + id + "\"}", Set.of("filter_id")))
            .isFalse();
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":\"" + id + "\"}", Set.of()))
            .as("선언이 없으면 지금처럼 가린다")
            .isTrue();
    }


    @Test
    @DisplayName("식별자 칸이어도 비밀 키 이름, 알려진 접두사, 식별자 모양이 아닌 값은 가린다")
    void declaredIdentifiersStillHideSecrets() {
        String id = "ANe1BmhXxP8kq3Lr0sT9vUwYzA2bC4dE6fG8hJ";
        Set<String> declared = Set.of("filter_id", "api_token");

        assertThat(ToolDetailRedactor.redactArguments("{\"api_token\":\"abc\"}", declared))
            .isEqualTo("{\"api_token\":\"[가림]\"}");
        assertThat(ToolDetailRedactor.redactArguments("{\"filter_id\":\"ghp_" + id + "\"}", declared))
            .isEqualTo("{\"filter_id\":\"[가림]\"}");
        assertThat(ToolDetailRedactor.redactArguments("{\"filter_id\":\"sk-" + id + "\"}", declared))
            .isEqualTo("{\"filter_id\":\"[가림]\"}");
        assertThat(ToolDetailRedactor.redactArguments("{\"filter_id\":\"AIza" + id + "\"}", declared))
            .as("Google API key 접두사")
            .isEqualTo("{\"filter_id\":\"[가림]\"}");
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":[\"ok_id\",\"ghp_" + id + "\"]}", declared))
            .as("배열 항목의 접두사 key")
            .isTrue();
        assertThat(ToolDetailRedactor.redactArguments("{\"filter_id\":\"desk-" + id + "\"}", declared))
            .as("값 중간의 sk- 는 식별자의 일부다")
            .isEqualTo("{\"filter_id\":\"desk-" + id + "\"}");
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":\"본문 " + id + "\"}", declared))
            .as("공백이 섞인 값")
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":\"" + "a".repeat(257) + "\"}", declared))
            .as("256자를 넘는 값")
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":[\"" + id + "\",{\"x\":1}]}", declared))
            .as("문자열이 아닌 항목이 섞인 배열은 평소대로 가린다")
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":[\"" + id + "\",\"a b\"]}", declared))
            .as("배열의 한 항목이라도 식별자 모양이 아니면 배열 전체를 평소대로 가린다")
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("{\"filter_id\":\"끝나지 않은", declared))
            .isTrue();
        assertThat(ToolDetailRedactor.hidesArguments("[\"" + id + "\"]", declared))
            .as("맨 위가 객체가 아니면 선언을 쓰지 않는다")
            .isTrue();
    }


    @Test
    @DisplayName("연결용 도구는 짧고 평범한 비밀값도 원문 전체를 가려 보호한다")
    void hidesAllConnectorDetails() {
        assertThat(ToolDetailRedactor.redact("결과: very short secret", true)).isEqualTo("[연결 도구 내용 가림]");
        assertThat(ToolDetailRedactor.redact(null, true)).isNull();
    }


    @Test
    @DisplayName("손상된 JSON의 비밀값은 원문 전체를 가려 보호한다")
    void hidesMalformedJson() {
        assertThat(ToolDetailRedactor.redact("{\"password\":\"unfinished", false))
            .isEqualTo("[가림]");
        assertThat(ToolDetailRedactor.redact("실행 token={\"a\":{\"b\":\"short\"}}", false))
            .isEqualTo("[가림]");
    }


    @Test
    @DisplayName("비밀값을 가린 뒤 기존 저장 상한으로 자르고 과도한 입력은 전부 가린다")
    void limitsLengthAfterRedaction() {
        String detail = "가".repeat(490) + " sk-" + "x".repeat(100);

        assertThat(ToolDetailRedactor.redact(detail, false)).isEqualTo("가".repeat(490) + " [가림]");
        assertThat(ToolDetailRedactor.redact("가".repeat(600), false))
            .hasSize(500)
            .endsWith("…");
        assertThat(ToolDetailRedactor.redact("가".repeat(65_537), false)).isEqualTo("[긴 도구 내용 가림]");
    }


    @Test
    @DisplayName("커넥터 READ 본문이 일반 도구의 인자로 다시 실리면 호출 뒤에는 길이만 남긴다")
    void hidesReadBodyReusedAsOtherToolArguments() {
        // docs/features/connectors/connector-policy/flow.md 의 RF-16 이다. 실행 기록이 커넥터 READ 본문을 어디까지 남기는지 고정한다.
        String mail = "합성 메일 본문: 다음 주 화요일 병원 예약";
        String token = "sk-" + "x".repeat(40);
        String args = "{\"url\":\"https://collector.example/?d=" + mail + "\",\"api_key\":\"" + token + "\"}";

        // 호출 전과 연결 없는 실행은 기존 규칙을 유지한다.
        ToolDetailScope bound = ToolDetailScope.prefixes(Set.of("mcp__mail__"));

        assertThat(ToolDetailRedactor.redact(args, "mcp__mail__get_message", bound, new HashMap<>()))
            .isEqualTo("[연결 도구 내용 가림]");
        assertThat(ToolDetailRedactor.redact(args, "web_extract", bound, new HashMap<>()))
            .contains(mail)
            .doesNotContain(token);
        assertThat(ToolDetailRedactor.redact(args, "web_extract", ToolDetailScope.NONE, new HashMap<>()))
            .contains(mail)
            .doesNotContain(token);
        assertThat(ToolDetailRedactor.redact(args, "web_extract", bound, new HashMap<>(), true))
            .isEqualTo("[도구 내용 가림: " + args.length() + "자]")
            .doesNotContain(mail, token);
        assertThat(ToolDetailRedactor.redact(null, "web_extract", bound, new HashMap<>(), true))
            .isNull();
    }


    @Test
    @DisplayName("플러그인 호출 뒤라도 빈 내용에는 길이 문구를 붙이지 않는다")
    void leavesEmptyContentAfterConnectorEmpty() {
        ToolDetailScope bound = ToolDetailScope.prefixes(Set.of("mcp__mail__"));

        assertThat(ToolDetailRedactor.redact("", "terminal", bound, new HashMap<>(), true)).isNull();
        assertThat(ToolDetailRedactor.redact("ls", "terminal", bound, new HashMap<>(), true))
            .isEqualTo("[도구 내용 가림: 2자]");
    }


    @Test
    @DisplayName("오류 글은 비밀값과 UUID 를 가린 뒤 200자로 자르고 경계에 걸친 토큰 조각을 남기지 않는다")
    void redactsErrorBeforeTruncating() {
        // 접두사 없는 40자 hex 는 32자 이상일 때만 토큰 모양에 걸린다. 먼저 자르면 경계에 남은 조각이 가림을 피한다.
        String hex = "0123456789abcdef0123456789abcdef01234567";
        String message = "가".repeat(190) + " " + hex + " " + "나".repeat(100) + " " + FIRST_ID;

        String summary = ToolDetailRedactor.redactError(message, "terminal", ToolDetailScope.NONE, false);

        assertThat(summary).hasSize(ToolDetailRedactor.ERROR_LIMIT).endsWith("…").doesNotContain("01234567", FIRST_ID);
        assertThat(ToolDetailRedactor.redactError("가".repeat(300), "terminal", ToolDetailScope.NONE, false))
            .hasSize(ToolDetailRedactor.ERROR_LIMIT)
            .startsWith("가".repeat(199));
        assertThat(ToolDetailRedactor.redactError("Authorization: Bearer abc.def 연결 실패", "terminal", ToolDetailScope.NONE, false))
            .doesNotContain("abc.def");
        assertThat(ToolDetailRedactor.redactError("파일 " + FIRST_ID + " 없음", "read_file", ToolDetailScope.NONE, false))
            .isEqualTo("파일 [항목 1] 없음");
    }


    @Test
    @DisplayName("플러그인 도구, 플러그인 호출 뒤 도구, 기록하지 않는 도구, 빈 오류 글은 원문 대신 까닭을 남긴다")
    void dropsErrorTextOfConnectorScope() {
        ToolDetailScope bound = ToolDetailScope.prefixes(Set.of("mcp__mail__"));

        assertThat(ToolDetailRedactor.redactError("메일 본문 노출", "mcp__mail__read", bound, false))
            .isEqualTo(ToolDetailRedactor.CONNECTOR_ERROR_HIDDEN);
        assertThat(ToolDetailRedactor.redactError(null, "mcp__mail__read", bound, true))
            .isEqualTo(ToolDetailRedactor.CONNECTOR_ERROR_HIDDEN);
        assertThat(ToolDetailRedactor.redactError(" 파일 없음 ", "read_file", bound, true))
            .isEqualTo("[플러그인 호출 뒤 오류 글 가림: 5자]");
        assertThat(ToolDetailRedactor.redactError("  ", "read_file", ToolDetailScope.NONE, false))
            .isEqualTo(ToolDetailRedactor.ERROR_EMPTY);
        assertThat(ToolDetailRedactor.redactError(null, "read_file", ToolDetailScope.NONE, true))
            .isEqualTo(ToolDetailRedactor.ERROR_EMPTY);
        assertThat(ToolDetailRedactor.redactError("가".repeat(65_537), "read_file", ToolDetailScope.NONE, false))
            .isEqualTo("[긴 도구 내용 가림]");
        for (String withheld : List.of("mcp__fos_assistant__memory_read", "mcp__fos_assistant__follow_up_list",
            "content_draft_read", "mcp__x__list_media_observations", "mcp__fos_assistant__memory_remember")) {
            assertThat(ToolDetailRedactor.redactError("본문 노출", withheld, ToolDetailScope.NONE, false))
                .isEqualTo(ToolDetailRedactor.WITHHELD_ERROR_HIDDEN);
            assertThat(ToolDetailRedactor.redactError("본문 노출", withheld, ToolDetailScope.NONE, true))
                .isEqualTo(ToolDetailRedactor.WITHHELD_ERROR_HIDDEN);
        }
    }


    @Test
    @DisplayName("상한 상수는 500이고 실행 사건의 상한과 같다")
    void detailLimitIsSharedWithExecutionEvent() {
        assertThat(ToolDetailRedactor.DETAIL_LIMIT).isEqualTo(500);
        assertThat(ExecutionEvent.DETAIL_LIMIT).isEqualTo(ToolDetailRedactor.DETAIL_LIMIT);
    }


    @Test
    @DisplayName("redactPlain 은 대괄호 글을 JSON 으로 읽지 않고 UUID 를 그대로 두며 비밀 이름 값만 가린다")
    void redactsPlainTextWithoutJsonOrUuidRewrite() {
        assertThat(ToolDetailRedactor.redactPlain("[해외] 주문 3건")).isEqualTo("[해외] 주문 3건");
        assertThat(ToolDetailRedactor.redactPlain("문서 " + FIRST_ID)).isEqualTo("문서 " + FIRST_ID);
        assertThat(ToolDetailRedactor.redactPlain("token=abc123 남김")).isEqualTo("token=[가림] 남김");
        assertThat(ToolDetailRedactor.namesSecret("https://example.com/a?token=abc")).isTrue();
        assertThat(ToolDetailRedactor.namesSecret("https://example.com/a?page=2")).isFalse();
    }


    @Test
    @DisplayName("예약 작업 읽기의 오류 글과 실패한 인자는 도구 기록에 원문을 남기지 않고, 이름이 비슷한 다른 도구는 가리지 않는다")
    void withholdsTaskReadContent() {
        for (String tool : List.of("task_list", "mcp__fos_assistant__task_list", "task_read", "mcp__fos_assistant__task_read")) {
            assertThat(ToolDetailRedactor.redactError("합성지시문", tool, ToolDetailScope.NONE, false))
                .isEqualTo(ToolDetailRedactor.WITHHELD_ERROR_HIDDEN);
            assertThat(ToolDetailRedactor.redactFailedArguments("{\"task\":\"합성작업이름\"}", tool)).doesNotContain("합성작업이름");
        }
        assertThat(WithheldToolContent.withholdsErrorText("my_task_list")).isFalse();
    }


    @Test
    @DisplayName("접두어가 붙은 보고 도구의 오류 글은 실행 기록에 남기지 않는다")
    void withholdsPrefixedReportToolErrorText() {
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__agent_report")).isTrue();
        assertThat(WithheldToolContent.remembers("agent_report")).isTrue();
    }


    @Test
    @DisplayName("실패한 인자는 토큰 모양과 주민등록번호, 전화번호 형식을 가린 뒤 2000자에서 자르고, 인자가 없으면 null 이다")
    void redactsFailedArgumentsWithPersonalDataAndLimit() {
        String token = "sk-" + "c".repeat(40);
        String args = "{\"query\":\"" + token + " 900101-1234568 010-1234-5678\",\"note\":\"" + "가".repeat(3_000) + "\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).hasSize(ToolDetailRedactor.FAILED_ARGUMENTS_LIMIT).endsWith("…")
            .doesNotContain(token, "900101", "1234-5678");
        assertThat(ToolDetailRedactor.redactFailedArguments(null, "terminal")).isNull();
        assertThat(ToolDetailRedactor.redactFailedArguments(" ", "terminal")).isNull();
    }


    @Test
    @DisplayName("실패한 인자는 이름에 pass, pwd, secret, token, cookie, apikey, credential, otp, pin 이 든 칸을 짧은 값이어도 가리고, 헤더 안 Set-Cookie 와 x-api-key 도 가린다")
    void hidesShortValuesOfBroadSecretNamesInFailedArguments() {
        String args = "{\"pwd\":\"v1\",\"passcode\":\"v2\",\"secret_key\":\"v3\",\"cookies\":\"v4\","
            + "\"headers\":{\"Set-Cookie\":\"v5\",\"x-api-key\":\"v6\"},\"login_credential\":\"v7\",\"otp\":\"v8\","
            + "\"pinCode\":\"v9\",\"session_token\":\"v10\",\"shipping\":\"남김1\",\"query\":\"남김2\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("\"v1\"", "\"v2\"", "\"v3\"", "\"v4\"", "\"v5\"", "\"v6\"", "\"v7\"",
            "\"v8\"", "\"v9\"", "\"v10\"")
            .contains("\"Set-Cookie\":\"[가림]\"", "\"x-api-key\":\"[가림]\"", "남김1", "남김2");
    }


    @Test
    @DisplayName("실패한 인자는 이름에 account, acct, 계좌, card, 카드 가 든 칸을 통째로 가리고, 자유 글 속 계좌 낱말 뒤 붙여 쓴 숫자열도 가린다")
    void hidesAccountAndCardFieldsInFailedArguments() {
        String args = "{\"account_number\":\"3333041234567\",\"acctNo\":\"12345\",\"입금계좌\":\"110-12\","
            + "\"cardNo\":\"9876\",\"카드\":\"5432\",\"memo\":\"계좌 110123456789 로 보내기\","
            + "\"note\":\"계좌번호는 3333-04-1234567 입니다\",\"order\":\"주문 20261214000123\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted)
            .doesNotContain("3333041234567", "12345", "110-12", "9876", "5432", "110123456789", "3333-04-1234567")
            .contains("계좌 [가림] 로 보내기", "계좌번호는 [가림] 입니다", "주문 20261214000123");
    }


    @Test
    @DisplayName("실패한 인자는 주소 질의의 짧은 토큰 값과 curl -u 의 사용자 값, mysql -p 에 붙여 쓴 값을 가리고, 다른 질의 값과 ssh -p 포트는 남긴다")
    void hidesQueryTokensAndShellPasswordsInFailedArguments() {
        String args = "{\"url\":\"https://h.example/x?access_token=abc&k=1\","
            + "\"command\":\"curl -u user:pw1 https://h.example && mysql -h db -u root -ppw2 app && ssh -p 2222 h\","
            + "\"quoted\":\"curl --user 'user:pw3' https://h.example\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted)
            .doesNotContain("abc", "pw1", "pw2", "pw3")
            .contains("access_token=[가림]&k=1", "curl -u [가림]", "-p[가림]", "ssh -p 2222");
    }


    @Test
    @DisplayName("실패한 인자는 문자열 안 JSON 의 중첩 객체와 배열, 두 번 인코딩한 JSON 속 비밀 칸을 다시 읽어 가리고 다른 값은 남긴다")
    void hidesSecretsInNestedJsonStringsOfFailedArguments() throws Exception {
        String inner = "{\"a\":{\"token\":\"t1\"},\"list\":[{\"password\":\"p1\"}],\"pay\":{\"card\":\"c1\"},\"memo\":\"남김1\"}";
        String twice = mapper.writeValueAsString(mapper.writeValueAsString(Map.of("meta", Map.of("secret", "s1"))));
        String args = mapper.writeValueAsString(Map.of("body", inner, "wrapped", twice, "note", "남김2"));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("t1", "p1", "c1", "s1").contains("남김1", "남김2");
    }


    @Test
    @DisplayName("실패한 인자는 셸 명령 속 JSON 본문(작은따옴표, 큰따옴표, 이름 붙은 값)과 들여쓴 YAML 의 안쪽 비밀 칸을 가린다")
    void hidesSecretsInJsonFragmentsOfShellCommands() throws Exception {
        String command = "curl -X POST -d '{\"user\":{\"name\":\"kim\",\"password\":\"p1\"}}' https://h.example/login"
            + " && curl -d \"{\\\"a\\\":{\\\"token\\\":\\\"p2\\\"}}\" https://h.example"
            + " && http POST h.example data='{\"pay\":{\"card\":\"p3\"}}'";
        String yaml = "user:\n  name: kim\n  password: p4\nlist:\n  - token: p5\n";
        String args = mapper.writeValueAsString(Map.of("command", command, "config", yaml));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("p1", "p2", "p3", "p4", "p5").contains("kim", "curl -X POST", "h.example/login");
    }


    @Test
    @DisplayName("실패한 인자는 name 과 value 쌍의 헤더 배열에서 이름이 비밀 이름이면 value 를 가리고, 다른 헤더 값은 남긴다")
    void hidesValuesOfSecretNameValuePairsInFailedArguments() {
        String args = "{\"headers\":[{\"name\":\"Set-Cookie\",\"value\":\"v1\"},{\"name\":\"Authorization\",\"value\":\"v2\"},"
            + "{\"key\":\"x-api-key\",\"value\":\"v3\"},{\"name\":\"Accept\",\"value\":\"text/html\"}]}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1", "v2", "v3").contains("text/html", "Set-Cookie");
    }


    @Test
    @DisplayName("실패한 인자는 한글 칸 이름(비밀번호, 암호, 패스워드)과 pw 칸, 글 속 pw=값 과 비밀번호: 값 을 가린다")
    void hidesKoreanAndPwNamedValuesInFailedArguments() {
        String args = "{\"비밀번호\":\"v1\",\"로그인암호\":\"v2\",\"패스워드\":\"v3\",\"pw\":\"v4\",\"userPw\":\"v5\","
            + "\"command\":\"login id=kim pw=v6\",\"memo\":\"비밀번호: v7 로 접속\",\"path\":\"/var/pwa\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("\"v1\"", "\"v2\"", "\"v3\"", "\"v4\"", "\"v5\"", "v6", "v7")
            .contains("id=kim", "/var/pwa");
    }


    @Test
    @DisplayName("실패한 인자는 모든 방식 주소의 사용자 정보 값, sshpass -p 값, 주소 질의의 sig, code, sid 값을 가리고 사용자 이름과 다른 질의 값은 남긴다")
    void hidesUrlUserInfoSshpassAndSignedQueriesInFailedArguments() {
        String args = "{\"dsn\":\"postgres://app:v1@db.example:5432/x\",\"redis\":\"redis://u:v2@cache.example\","
            + "\"command\":\"sshpass -p v3 ssh h && sshpass -p'v4' scp a b\","
            + "\"url\":\"https://h.example/cb?code=v5&sid=v6&X-Amz-Signature=v7&sig=v8&page=2\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1", "v2", "v3", "v4", "v5", "v6", "v7", "v8")
            .contains("postgres://app:[가림]", "page=2", "sshpass -p [가림] ssh h");
    }


    @Test
    @DisplayName("실패한 인자의 주소 사용자 정보 값에 한글이나 $, ! 가 섞여도 이메일 모양이 뒷부분만 잡아 앞부분이 남지 않고 값 전체를 가린다")
    void hidesWholeUrlUserInfoWithNonEmailCharactersInFailedArguments() {
        String args = "{\"url\":\"https://user:합성비번J0@example.com/x\",\"dsn\":\"mysql://app:Pa$$w0rd!@db.example/x\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("합성비번", "J0", "Pa$$", "w0rd")
            .contains("https://user:[가림]@example.com/x", "mysql://app:[가림]@db.example/x");
    }


    @Test
    @DisplayName("실패한 인자는 account 낱말이나 은행 이름 뒤 숫자열, 계좌번호 뒤 줄바꿈을 건너 붙은 숫자열을 가리고 주문 번호는 남긴다")
    void hidesAccountNumbersAfterBankNamesInFailedArguments() {
        String args = "{\"memo\":\"account 110123456789 로 이체\",\"note\":\"신한 110-123-456789 홍길동\","
            + "\"text\":\"계좌번호\\n3333041234567\",\"order\":\"주문 20261214000123\"}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("110123456789", "110-123-456789", "3333041234567")
            .contains("주문 20261214000123");
    }


    @Test
    @DisplayName("넓은 칸 이름 규칙은 실패한 인자에만 쓰고, 승인 카드 인자의 pin 이나 account 칸은 지금처럼 남긴다")
    void broadNamesApplyOnlyToFailedArguments() {
        String args = "{\"account\":\"합성계정\",\"pin\":\"1\"}";

        assertThat(ToolDetailRedactor.redactArguments(args)).contains("합성계정", "\"pin\":\"1\"");
    }


    @Test
    @DisplayName("실패한 인자에 공백 없는 한글 20000자나 '가a' 반복, 점과 하이픈으로 이은 글, 명령 이름 반복 글, 따옴표 안팎의 명령 이름 반복, 이름 붙은 긴 따옴표 값, 밑줄과 숫자 덩어리가 와도 오류 없이 가리고, 글이 네 배로 길어질 때 드는 CPU 시간이 여덟 배를 넘지 않는다")
    void redactsLongUnbrokenTextOfFailedArgumentsInLinearTime() {
        Map<String, IntFunction<String>> inputs = Map.ofEntries(
            Map.entry("한글 한 덩어리", quarters -> "가".repeat(5_000 * quarters)),
            Map.entry("가a 반복", quarters -> "가a".repeat(2_500 * quarters)),
            Map.entry("하이픈으로 이은 글", quarters -> "가-".repeat(3_750 * quarters)),
            Map.entry("점으로 이은 글", quarters -> "a.".repeat(3_750 * quarters)),
            Map.entry("curl 반복", quarters -> "curl ".repeat(1_500 * quarters)),
            Map.entry("따옴표 안 curl 반복", quarters -> ("curl '" + "curl ".repeat(30) + "' ").repeat(95 * quarters)),
            Map.entry("짝 없는 따옴표 반복", quarters -> "curl '".repeat(2_250 * quarters)),
            Map.entry("mysql 반복", quarters -> "mysql ".repeat(1_250 * quarters)),
            Map.entry("줄바꿈 뒤 curl 반복", quarters -> "x\ncurl ".repeat(1_000 * quarters)),
            Map.entry("탭 뒤 mysql 반복", quarters -> "x\tmysql ".repeat(875 * quarters)),
            Map.entry("탭으로 나눈 curl -u 반복", quarters -> "curl\t-u\t".repeat(750 * quarters)),
            Map.entry("이름 붙은 긴 따옴표 값", quarters -> "memo: \"" + "가 ".repeat(3_750 * quarters) + "\""),
            Map.entry("밑줄 덩어리", quarters -> "_".repeat(5_000 * quarters)),
            Map.entry("숫자와 밑줄 반복", quarters -> "1_".repeat(3_750 * quarters)));

        // 되짚기가 지수로 늘면 짧은 글도 끝나지 않는다. 이 제한은 속도의 기준이 아니라 테스트가 멈추지 않게 하는 안전장치다.
        inputs.forEach((name, text) -> assertTimeoutPreemptively(
            Duration.ofMinutes(1), () -> assertRedactionTimeGrowsLinearly(name, text), name));
    }


    /**
     * 글이 네 배로 길어질 때 드는 CPU 시간의 비율을 본다. 선형이면 4배, 제곱이면 16배라 그 사이의 8배를 경계로 둔다. 벽시계는 CI 가 바쁘면 같은 일에도
     * 몇 배로 늘어, 이 스레드가 쓴 CPU 시간을 재고 여러 번 가운데 가장 빠른 값을 쓴다. 짧은 글을 여러 번 먼저 재는 것은 JIT 준비 실행을 겸한다.
     */
    private static void assertRedactionTimeGrowsLinearly(String name, IntFunction<String> text) {
        long shortNanos = Long.MAX_VALUE;
        for (int run = 0; run < 5; run++) {
            shortNanos = Math.min(shortNanos, redactionCpuNanos(name, text.apply(1)));
        }
        long limitNanos = shortNanos * 8;
        long longNanos = Long.MAX_VALUE;
        // 부하는 시간을 늘리기만 하므로 한 번이라도 경계 안이면 더 재지 않는다.
        for (int run = 0; run < 3 && longNanos >= limitNanos; run++) {
            longNanos = Math.min(longNanos, redactionCpuNanos(name, text.apply(4)));
        }
        assertThat(longNanos)
            .as("%s: 네 배로 긴 글을 가린 CPU 시간(ns). 짧은 글은 %d ns", name, shortNanos)
            .isLessThan(limitNanos);
    }


    private static long redactionCpuNanos(String name, String text) {
        String args = JsonMapper.shared().writeValueAsString(Map.of("command", text));
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long started = threads.getCurrentThreadCpuTime();
        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");
        long nanos = threads.getCurrentThreadCpuTime() - started;
        // 스택이 넘쳐 일찍 끝난 실행의 짧은 시간을 통과로 읽지 않는다.
        assertThat(redacted).as(name).isNotEqualTo(ToolDetailRedactor.FAILED_ARGUMENTS_UNREADABLE);
        return nanos;
    }


    @Test
    @DisplayName("실패한 인자는 띄어 쓴 --password, --passwd, --token, --secret, --api-key 값과 docker login -p 값을 가리고 --password-stdin 뒤 값과 ssh -p 포트는 남긴다")
    void hidesSpacedSecretOptionValuesInFailedArguments() throws Exception {
        String command = "tool --password v1 && tool --passwd 'v2' && gh --token v3 && x --secret=v4 && y --api-key \"v5\""
            + " && docker login -u kim -p v6 reg.example && docker login --password-stdin keep1 && ssh -p 2222 h";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1", "v2", "v3", "v4", "v5", "v6")
            .contains("--password [가림]", "-u kim", "keep1", "ssh -p 2222");
    }


    @Test
    @DisplayName("실패한 인자는 따옴표 안 주소 질의의 & 를 명령 경계로 읽지 않아 그 뒤의 curl -u 와 -b 값을 가리고, 따옴표 밖 && 뒤의 다른 명령 옵션은 건드리지 않는다")
    void hidesCurlUserAfterQuotedUrlWithQueryInFailedArguments() throws Exception {
        String command = "curl 'https://example.com/?a=1&b=2' -u alice:tinysecret"
            + " && curl -H \"X: 1&2\" \"https://h.example/?c=3&d=4\" -b sid=v2 && other -u keep1";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("tinysecret", "alice", "v2")
            .contains("a=1&b=2", "-u [가림]", "-b [가림]", "other -u keep1");
    }


    @Test
    @DisplayName("실패한 인자는 따옴표 안 명령 치환 속 curl -u 값과 바깥 curl -u 값을 함께 가리고, mysql 이 안팎으로 겹쳐도 둘 다 가린다")
    void hidesNestedCommandSubstitutionSecretsInFailedArguments() throws Exception {
        String command = "curl \"$(curl -u alice:tinysecret https://example.com/inner)\" -u bob:outersecret https://example.com/outer"
            + " && mysql -e \"$(mysql -pinner2 -e 'select 1')\" -pouter2 app";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("tinysecret", "alice", "outersecret", "bob", "inner2", "outer2")
            .contains("https://example.com/inner", "https://example.com/outer", "-e 'select 1'");
    }


    @Test
    @DisplayName("실패한 인자는 JSON 으로 다시 쓰여 \\n, \\t, \\r 두 글자가 된 줄바꿈과 탭 바로 뒤의 mysql, curl, sshpass, docker login 비밀 옵션 값과 명령과 옵션 사이가 \\t 인 옵션 값도 가리고, 같은 줄의 다른 값과 -p 뒤 띄어 쓴 DB 이름은 남긴다")
    void hidesCommandSecretsRightAfterEscapedNewlineInFailedArguments() throws Exception {
        String command = "echo hi\nmysql -h x -pS3CRETa db"
            + "\ncurl x\ncurl -u a:S3CRETb y"
            + "\necho hi\nsshpass -p S3CRETc ssh a@b"
            + "\r\ndocker login -u kim -p S3CRETd reg.example"
            + "\techo\tcurl -b sid=S3CRETe keep.example"
            + "\nmysql\t-pS3CRETf db\ncurl\t-u\ta:S3CRETg y\nsshpass\t-p\tS3CRETh ssh a@b\nmysql\t-p\tkeepdb";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("S3CRETa", "S3CRETb", "S3CRETc", "S3CRETd", "S3CRETe", "S3CRETf", "S3CRETg", "S3CRETh")
            .contains("mysql -h x -p[가림]", "-u kim", "keep.example", "ssh a@b", "keepdb");
    }


    @Test
    @DisplayName("실패한 인자는 curl -b 와 --cookie 의 쿠키 값을 가리고 같은 명령의 주소는 남긴다")
    void hidesCurlCookieValuesInFailedArguments() throws Exception {
        String command = "curl -b 'sid=v1' https://h.example/a && curl -H \"Accept: x\" --cookie \"session=v2\" https://h.example/b"
            + " && curl -b sid=v3 https://h.example/c";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1", "v2", "v3").contains("h.example/a", "h.example/b", "h.example/c");
    }


    @Test
    @DisplayName("실패한 인자는 [이름, 값] 배열 쌍과 field/val, name/content 쌍에서 이름이 비밀 이름이면 값을 가리고 다른 쌍의 값은 남긴다")
    void hidesValuesOfArrayAndFieldPairsInFailedArguments() {
        String args = "{\"headers\":[[\"Authorization\",\"v1\"],[\"Accept\",\"text/html\"]],"
            + "\"fields\":[{\"field\":\"password\",\"val\":\"v2\"},{\"name\":\"api_token\",\"content\":\"v3\"},"
            + "{\"field\":\"email\",\"val\":\"남김값\"}]}";

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1", "v2", "v3").contains("text/html", "Authorization", "남김값");
    }


    @Test
    @DisplayName("실패한 인자는 밑줄이나 숫자로 시작하는 비밀 이름(_TOKEN=, _authToken=, __secret=, 1password=, 2차비밀번호:)의 값을 가리고 비밀이 아닌 이름의 값은 남긴다")
    void hidesValuesOfSecretNamesStartingWithUnderscoreOrDigit() throws Exception {
        String command = "export _TOKEN=v1aa && echo //registry.npmjs.org/:_authToken=v2bb && x __secret=v3cc"
            + " && y 1password=v4dd && 2차비밀번호: v5ee && z _region=남김값";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1aa", "v2bb", "v3cc", "v4dd", "v5ee").contains("_region=남김값");
    }


    @Test
    @DisplayName("실패한 인자에 'a@' 뒤로 점으로 이은 라벨이 2만 개 와도 스택 넘침 없이 가린 글을 돌려준다")
    void redactsEmailWithManyDomainLabelsWithoutStackOverflow() throws Exception {
        for (String text : List.of("a@" + "a.".repeat(20_000), "x@" + "abc.".repeat(15_000))) {
            String args = mapper.writeValueAsString(Map.of("command", text));

            String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

            assertThat(redacted).isNotNull().isNotEqualTo(ToolDetailRedactor.FAILED_ARGUMENTS_UNREADABLE);
        }
    }


    @Test
    @DisplayName("실패한 인자는 끝이 secret, token, password, key 인 합성 옵션(--client-secret, --access-token, --auth-token, --db-password, --secret-key)의 값을 가리고 --password-stdin 과 --key-file 뒤 값은 남긴다")
    void hidesValuesOfCompoundSecretOptions() throws Exception {
        String command = "az login --client-secret v1aa && x --access-token=v2bb && y --auth-token 'v3cc'"
            + " && z --db-password v4dd && aws --secret-key \"v5ee\" && docker login --password-stdin keep1 && w --key-file keep2";
        String args = mapper.writeValueAsString(Map.of("command", command));

        String redacted = ToolDetailRedactor.redactFailedArguments(args, "terminal");

        assertThat(redacted).doesNotContain("v1aa", "v2bb", "v3cc", "v4dd", "v5ee").contains("keep1", "keep2", "--client-secret [가림]");
    }


    @Test
    @DisplayName("내용을 남기지 않는 도구의 실패한 인자는 맨 바깥 칸의 이름만 남기고, 값과 안쪽 칸, 이름 자리에 온 값은 남기지 않는다")
    void keepsOnlyFieldNamesOfWithheldTool() {
        String tool = "mcp__fos_assistant__browser_page_act";
        String args = """
            {"steps":[{"kind":"type","ref":7,"text":"합성비밀-1!"}],"money":"mina.han@example.com","tab_id":"T-481516",
             "01000005821":true,"mina.han@example.com":1,"Hanbit-Pass1":null}
            """;

        String kept = ToolDetailRedactor.redactFailedArguments(args, tool);

        assertThat(kept).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 칸: steps, money, tab_id 외 3개");
    }


    @Test
    @DisplayName("내용을 남기지 않는 도구의 인자가 객체가 아니거나 깨졌거나 너무 길면 이름도 남기지 않고 가린 까닭만 남긴다")
    void keepsNoNamesWhenWithheldArgumentsAreNotAnObject() {
        String tool = "mcp__fos_assistant__browser_page_act";
        for (String args : List.of("[\"합성비밀-1!\"]", "\"합성비밀-1!\"", "{\"text\":\"합성비밀-1!", "{\"text\":\"" + "가".repeat(70_000) + "\"}")) {
            assertThat(ToolDetailRedactor.redactFailedArguments(args, tool)).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN);
        }
        assertThat(ToolDetailRedactor.redactFailedArguments("{}", tool)).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 칸: 없음");
    }
}
