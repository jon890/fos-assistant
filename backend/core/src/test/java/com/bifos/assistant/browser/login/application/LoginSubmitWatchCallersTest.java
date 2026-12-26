package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 원격 화면에서 사람이 넣은 로그인 값을 읽는 제출 감지({@link LoginSubmitWatch})를 로그인 넘기기의 원격 화면({@link BrowserLogins#screen})만 거는지 본다.
 * 내 브라우저 보기나 결제 넘기기처럼 다른 까닭으로 연 원격 화면에서 감지를 걸면 사람이 넣은 값이 서버로 온다(대화 안 로그인 스펙 REQ3, REQ35).
 */
@DisplayName("제출 감지를 거는 곳")
class LoginSubmitWatchCallersTest {

    private static final List<Path> ROOTS = List.of(Path.of("shared/src/main/java"), Path.of("user/src/main/java"),
        Path.of("core/src/main/java"), Path.of("quality/src/main/java"), Path.of("admin/src/main/java"), Path.of("app/src/main/java"));


    @Test
    @DisplayName("제출 감지는 로그인 카드의 원격 화면 진입 한 곳에서만 걸고, 다른 원격 화면 코드는 감지를 알지 못한다")
    void onlyLoginCardScreenWatches() throws IOException {
        List<String> users = sources().filter(file -> read(file).contains("LoginSubmitWatch")).map(file -> file.getFileName().toString()).sorted().toList();
        assertThat(users).containsExactly("BrowserLogins.java", "LoginSubmitWatch.java");

        String logins = read(sources().filter(file -> file.getFileName().toString().equals("BrowserLogins.java")).findFirst().orElseThrow());
        assertThat(logins.split("watcher\\.watch\\(", -1)).as("감지를 거는 호출 수").hasSize(2);
        int screen = logins.indexOf("public LoginCardState screen(");
        int call = logins.indexOf("watcher.watch(");
        assertThat(call).as("감지는 원격 화면 진입 안에서 건다").isGreaterThan(screen).isLessThan(logins.indexOf("public LoginCardState done("));
    }


    private static Stream<Path> sources() throws IOException {
        Stream<Path> all = Stream.empty();
        for (Path root : ROOTS) {
            all = Stream.concat(all, Files.walk(root).filter(file -> file.toString().endsWith(".java")));
        }
        return all;
    }


    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
