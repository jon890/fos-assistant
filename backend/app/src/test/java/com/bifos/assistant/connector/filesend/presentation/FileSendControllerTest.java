package com.bifos.assistant.connector.filesend.presentation;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.connector.filesend.application.FileSends;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.connectors.FileSendPreviewView;
import com.bifos.assistant.shared.contract.connectors.FileSendResultView;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.ConnectorsResponseContract;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FileSendControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final UUID TICKET = UUID.fromString("0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f");
    private static final String SEND = "/api/v1/file-sends";
    private static final String PREVIEW = SEND + "/previews";
    private static final String PREVIEW_BODY = "{\"connectorId\":\"demo-notes\",\"fileId\":31}";
    private static final String SEND_BODY = "{\"ticket\":\"" + TICKET + "\"}";

    private final FileSends sends = mock(FileSends.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FileSendController(sends, currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(ConnectorsResponseContract.matches())
        .build();


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(MEMBER);
    }


    @Test
    @DisplayName("보낼 수 있는 연결과 확인 창, 보낸 결과를 계약 모양으로 준다")
    void answersInContractShape() throws Exception {
        when(sends.targets(7L)).thenReturn(List.of(new FileSendTargetView("demo-notes", "내 메모로 보내기", 10L)));
        when(sends.preview(7L, "demo-notes", 31L))
            .thenReturn(new FileSendPreviewView(TICKET, "member@example.com", "확인서.pdf", 3L));
        when(sends.send(7L, TICKET)).thenReturn(new FileSendResultView(false, "member@example.com"));

        mvc.perform(get(SEND + "/targets")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].label").value("내 메모로 보내기"));
        mvc.perform(json(PREVIEW, PREVIEW_BODY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.address").value("member@example.com"));
        mvc.perform(json(SEND, SEND_BODY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.confirmed").value(false));
    }


    @Test
    @DisplayName("요청에 받는 사람이나 내용을 넣어도 확인한 표만 쓰고, 표가 없으면 거절한다")
    void ignoresRecipientAndContent() throws Exception {
        when(sends.send(7L, TICKET)).thenReturn(new FileSendResultView(true, "member@example.com"));

        mvc.perform(json(SEND, SEND_BODY.replace("}", ",\"to\":\"other@example.com\",\"content\":\"AAAA\"}")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.address").value("member@example.com"));
        mvc.perform(json(SEND, "{\"to\":\"other@example.com\"}")).andExpect(status().isBadRequest());

        verify(sends).send(7L, TICKET);
        verifyNoMoreInteractions(sends);
    }


    @Test
    @DisplayName("이미 쓴 확인은 410, 너무 큰 파일은 413 으로 거절한다")
    void reportsExpiredAndTooLarge() throws Exception {
        when(sends.send(7L, TICKET)).thenThrow(new ApiException(ErrorCode.FILE_SEND_EXPIRED, "expired"));
        when(sends.preview(7L, "demo-notes", 31L)).thenThrow(new ApiException(ErrorCode.FILE_SEND_TOO_LARGE, "too large"));

        mvc.perform(json(SEND, SEND_BODY))
            .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("FILE_SEND_EXPIRED"));
        mvc.perform(json(PREVIEW, PREVIEW_BODY))
            .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.code").value("FILE_SEND_TOO_LARGE"));
    }


    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
