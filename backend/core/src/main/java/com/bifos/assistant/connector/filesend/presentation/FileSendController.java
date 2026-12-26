package com.bifos.assistant.connector.filesend.presentation;

import com.bifos.assistant.connector.filesend.application.FileSends;
import com.bifos.assistant.connector.filesend.presentation.dto.FileSendPreviewRequest;
import com.bifos.assistant.connector.filesend.presentation.dto.FileSendRequest;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.connectors.FileSendPreviewView;
import com.bifos.assistant.shared.contract.connectors.FileSendResultView;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 내 파일을 연결한 계정 자신에게 보낸다. 사용자는 로그인에서만 정하고, 요청은 파일 번호와 확인 표만 준다. */
@RestController
@RequestMapping("/api/v1/file-sends")
@RequiredArgsConstructor
public class FileSendController {
    private final FileSends sends;
    private final CurrentUserProvider currentUser;


    @GetMapping("/targets")
    public List<FileSendTargetView> targets() {
        return sends.targets(currentUser.require().id());
    }


    @PostMapping("/previews")
    public FileSendPreviewView preview(@Valid @RequestBody FileSendPreviewRequest request) {
        return sends.preview(currentUser.require().id(), request.connectorId(), request.fileId());
    }


    @PostMapping
    public FileSendResultView send(@Valid @RequestBody FileSendRequest request) {
        return sends.send(currentUser.require().id(), request.ticket());
    }
}
