package com.bifos.assistant.workspace.presentation;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.workspace.application.service.WorkspaceImportService;
import com.bifos.assistant.workspace.application.service.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceDeleter;
import com.bifos.assistant.workspace.domain.WorkspaceDeletion;
import com.bifos.assistant.workspace.domain.WorkspaceEntryKind;
import com.bifos.assistant.workspace.domain.WorkspacePath;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 지우기 경로가 주인과 경로를 요청자로 정하고, 도우미를 부르기 전에 거절할 것을 거절하는지 본다. 계약은
 * {@code docs/features/agent/workspace/flow.md} 의 「지우기」 다.
 *
 * <p>도우미는 받은 인자를 기록하는 가짜다. 실행 공간 루트는 임시 디렉터리다.
 */
@BackendIntegrationTest
class WorkspaceControllerDeleteTest {

    private static final CurrentUser MEMBER = new CurrentUser(301L, "kid@example.com", "아이", 1L, UserRole.MEMBER);
    private static final String SOCKET = "/helper.sock";

    @TempDir
    Path root;

    @Autowired
    WorkspaceImportService importer;

    @Autowired
    AgentService agentService;

    @Autowired
    UserExecutionLimiter limiter;

    private final List<String> calls = new ArrayList<>();
    private RuntimeException helperFailure;
    private boolean contractHelper;
    private PathChange beforeHelper = target -> {
    };


    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(MEMBER, null, List.of()));
        Files.createDirectory(root.resolve("u301"));
        Path sibling = Files.createDirectories(root.resolve("u302"));
        Files.writeString(sibling.resolve("b.txt"), "sibling");
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("요청자의 파일을 지우면 도우미가 받은 주인은 요청자이고 경로는 요청한 경로다")
    void deletesOwnEntryAsRequester() throws Exception {
        Files.writeString(root.resolve("u301/a.txt"), "mine");

        mvc(SOCKET)
            .perform(delete("/api/v1/workspace/entries").param("path", "a.txt"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.kind").value("FILE"))
            .andExpect(jsonPath("$.entries").value(1))
            .andExpect(jsonPath("$.bytes").value(4));

        assertThat(calls).containsExactly("u301 a.txt 10000");
    }


    @Test
    @DisplayName("상위 조각은 400 이고 남의 공간에만 있는 경로는 404 이며 도우미를 부르지 않는다")
    void rejectsOtherUsersPathWithoutCallingHelper() throws Exception {
        MockMvc mvc = mvc(SOCKET);

        mvc.perform(delete("/api/v1/workspace/entries").param("path", "../u302/b.txt"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));
        mvc.perform(delete("/api/v1/workspace/entries").param("path", "b.txt"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.WORKSPACE_ENTRY_NOT_FOUND.name()));

        assertThat(calls).isEmpty();
    }


    @Test
    @DisplayName("빈 경로는 400 이고 링크를 지나는 경로는 404 이며 도우미를 부르지 않는다")
    void rejectsEmptyAndLinkedPathWithoutCallingHelper() throws Exception {
        Files.createSymbolicLink(root.resolve("u301/peek"), root.resolve("u302"));
        MockMvc mvc = mvc(SOCKET);

        mvc.perform(delete("/api/v1/workspace/entries").param("path", ""))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));
        mvc.perform(delete("/api/v1/workspace/entries"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));
        mvc.perform(delete("/api/v1/workspace/entries").param("path", "peek/b.txt"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.WORKSPACE_ENTRY_NOT_FOUND.name()));

        assertThat(calls).isEmpty();
    }


    @Test
    @DisplayName("도우미가 항목이 너무 많다고 답하면 409 다")
    void passesHelperRejection() throws Exception {
        Files.createDirectory(root.resolve("u301/many"));
        helperFailure = new ApiException(ErrorCode.WORKSPACE_DELETE_TOO_MANY, "too many");

        mvc(SOCKET)
            .perform(delete("/api/v1/workspace/entries").param("path", "many"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value(ErrorCode.WORKSPACE_DELETE_TOO_MANY.name()));

        assertThat(calls).containsExactly("u301 many 10000");
    }


    @Test
    @DisplayName("socket 이 비면 지우기는 503 이고 상태의 deletable 이 거짓이다")
    void rejectsWhenSocketIsNotConfigured() throws Exception {
        Files.writeString(root.resolve("u301/a.txt"), "mine");
        MockMvc mvc = mvc("");

        mvc.perform(delete("/api/v1/workspace/entries").param("path", "a.txt"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value(ErrorCode.WORKSPACE_DELETE_UNAVAILABLE.name()));
        mvc.perform(get("/api/v1/workspace")).andExpect(jsonPath("$.deletable").value(false));

        assertThat(calls).isEmpty();
    }


    @Test
    @DisplayName("파일만 지우기는 파일이면 도우미에 항목 상한 0 으로 지우고, 없으면 도우미를 부르지 않고 끝난 것으로 답한다")
    void deleteFileUsesZeroEntryLimit() throws Exception {
        Files.writeString(root.resolve("u301/a.txt"), "mine");
        WorkspaceService service = service(SOCKET);

        assertThat(service.deleteFile(MEMBER, "a.txt")).isTrue();
        assertThat(service.deleteFile(MEMBER, "missing.txt")).isTrue();

        assertThat(calls).containsExactly("u301 a.txt 0");
    }


    @Test
    @DisplayName("파일만 지우기는 처음부터 폴더면 도우미를 부르지 않고 거짓이다. 확인 뒤 내용 있는 폴더로 바뀌면 도우미가 항목 상한 0 으로 지우지 않아 폴더와 안의 파일이 남고, 빈 폴더로 바뀌면 지워질 수 있다(받아들인 범위)")
    void deleteFileKeepsDirectoriesWithContent() throws Exception {
        Files.createDirectory(root.resolve("u301/dir"));
        Files.writeString(root.resolve("u301/full.txt"), "file at check time");
        Files.writeString(root.resolve("u301/empty.txt"), "file at check time");
        WorkspaceService service = service(SOCKET);

        assertThat(service.deleteFile(MEMBER, "dir")).isFalse();
        assertThat(calls).isEmpty();

        contractHelper = true;
        beforeHelper = target -> {
            Files.delete(target);
            Files.createDirectory(target);
            if (target.getFileName().toString().equals("full.txt")) {
                Files.writeString(target.resolve("inner.txt"), "keep");
            }
        };
        assertThat(service.deleteFile(MEMBER, "full.txt")).isFalse();
        assertThat(root.resolve("u301/full.txt/inner.txt")).hasContent("keep");

        assertThat(service.deleteFile(MEMBER, "empty.txt")).isTrue();
        assertThat(root.resolve("u301/empty.txt")).doesNotExist();
        assertThat(calls).containsExactly("u301 full.txt 0", "u301 empty.txt 0");
    }


    /** 도우미가 지우기 직전에 경로를 바꾼다. 확인과 지우기 사이의 경합을 만든다. */
    private interface PathChange {

        void change(Path target) throws IOException;
    }


    /** 계약(docs/features/agent/workspace/flow.md 의 「지우기」)대로 지우는 대역이다. 폴더는 안의 항목을 세어 상한을 넘으면 지우지 않는다. */
    private WorkspaceDeletion contractDelete(String owner, WorkspacePath path, int maxEntries) throws IOException {
        Path target = root.resolve(owner).resolve(path.value());
        beforeHelper.change(target);
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            long entries;
            try (Stream<Path> inside = Files.list(target)) {
                entries = inside.count();
            }
            if (entries > maxEntries) {
                throw new ApiException(ErrorCode.WORKSPACE_DELETE_TOO_MANY, "too many");
            }
            Files.delete(target);
            return new WorkspaceDeletion(WorkspaceEntryKind.DIRECTORY, 1, 0);
        }
        Files.delete(target);
        return new WorkspaceDeletion(WorkspaceEntryKind.FILE, 1, 0);
    }


    private MockMvc mvc(String socket) {
        return MockMvcBuilders.standaloneSetup(new WorkspaceController(service(socket), importer, new CurrentUserProvider()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("agent"))
            .build();
    }


    private WorkspaceService service(String socket) {
        WorkspaceDeleter deleter = (owner, path, maxEntries) -> {
            calls.add(owner + " " + path.value() + " " + maxEntries);
            if (helperFailure != null) {
                throw helperFailure;
            }
            if (contractHelper) {
                try {
                    return contractDelete(owner, path, maxEntries);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
            return new WorkspaceDeletion(WorkspaceEntryKind.FILE, 1, 4);
        };
        WorkspaceService service = new WorkspaceService(
            LiveProperties.fixed(WorkspaceProperties.class, new WorkspaceProperties(root.toString(), socket)),
            agentService,
            limiter,
            deleter);
        return service;
    }
}
