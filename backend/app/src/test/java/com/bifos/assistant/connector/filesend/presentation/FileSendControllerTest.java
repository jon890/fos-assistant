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
import com.bifos.assistant.connector.filesend.application.dto.FileSent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.ConnectorsResponseContract;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FileSendControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final String REQUEST = "0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f";
    private static final String SEND = "/api/v1/file-sends";
    private static final String SEND_BODY = "{\"connectorId\":\"demo-notes\",\"fileId\":31,\"requestId\":\"" + REQUEST + "\"}";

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
    @DisplayName("보낼 수 있는 연결과 보낸 결과를 계약 모양으로 준다")
    void answersInContractShape() throws Exception {
        when(sends.targets(7L)).thenReturn(List.of(new FileSendTargetView("demo-notes", "내 메모로 보내기", 10L)));
        when(sends.send(7L, "demo-notes", 31L, REQUEST)).thenReturn(new FileSent(false, false, "member@example.com", "확인서.pdf"));

        mvc.perform(get(SEND + "/targets")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].label").value("내 메모로 보내기"));
        mvc.perform(json(SEND, SEND_BODY))
            .andExpect(status().isOk()).andExpect(jsonPath("$.confirmed").value(false));
    }


    @Test
    @DisplayName("요청에 받는 사람이나 내용을 넣어도 쓰지 않고, 누른 번호가 없으면 거절한다")
    void ignoresRecipientAndContent() throws Exception {
        when(sends.send(7L, "demo-notes", 31L, REQUEST)).thenReturn(new FileSent(true, false, "member@example.com", "확인서.pdf"));

        mvc.perform(json(SEND, SEND_BODY.replace("}", ",\"to\":\"other@example.com\",\"content\":\"AAAA\"}")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.address").value("member@example.com"));
        mvc.perform(json(SEND, "{\"connectorId\":\"demo-notes\",\"fileId\":31}")).andExpect(status().isBadRequest());

        verify(sends).send(7L, "demo-notes", 31L, REQUEST);
        verifyNoMoreInteractions(sends);
    }


    @Test
    @DisplayName("너무 큰 파일은 413, 남의 파일은 404 로 거절한다")
    void reportsTooLargeAndMissing() throws Exception {
        when(sends.send(7L, "demo-notes", 31L, REQUEST)).thenThrow(new ApiException(ErrorCode.FILE_SEND_TOO_LARGE, "too large"))
            .thenThrow(new ApiException(ErrorCode.ARTIFACT_NOT_FOUND, "missing"));

        mvc.perform(json(SEND, SEND_BODY))
            .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.code").value("FILE_SEND_TOO_LARGE"));
        mvc.perform(json(SEND, SEND_BODY)).andExpect(status().isNotFound());
    }


    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
