package com.bifos.assistant.memory.presentation;

import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.presentation.MemoryDtos.CollectionView;
import com.bifos.assistant.memory.presentation.MemoryDtos.CreateDocumentRequest;
import com.bifos.assistant.memory.presentation.MemoryDtos.DocumentSummaryView;
import com.bifos.assistant.memory.presentation.MemoryDtos.DocumentView;
import com.bifos.assistant.memory.presentation.MemoryDtos.PlaceDocumentRequest;
import com.bifos.assistant.memory.presentation.MemoryDtos.UpdateDocumentRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사용자가 자기 문서를 쓰고 고치는 API 다(ADR-057). 웹의 JWT 로 부르고 요청자가 주인인 USER 범위의 문서만 다룬다.
 * 삭제는 {@code DELETE /api/v1/memories/{id}} 를 그대로 쓴다.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MemoryDocumentController {

    private final MemoryService memories;
    private final CurrentUserProvider currentUser;
    private final KnowledgeDocuments knowledge;
    private final MemoryProvenanceLinks provenance;


    @GetMapping("/memory-documents")
    public List<DocumentSummaryView> list() {
        CurrentUser user = currentUser.require();
        List<Memory> documents = memories.documentsOf(user);
        Map<Long, List<ProvenanceLink>> byProvenance = provenance.of(user, documents);
        return documents.stream()
            .map(document -> DocumentSummaryView.from(document, byProvenance.get(document.id())))
            .toList();
    }


    @GetMapping("/memory-documents/{id}")
    public DocumentView get(@PathVariable Long id) {
        Memory memory = memories.documentFor(currentUser.require(), id);
        return DocumentView.from(memory, memories.contentOf(memory));
    }


    @PostMapping("/memory-documents")
    public DocumentView create(@Valid @RequestBody CreateDocumentRequest request) {
        CurrentUser user = currentUser.require();
        Memory memory = memories.createDocument(
            user,
            request.collection(),
            request.documentKey(),
            request.title(),
            request.content());
        return DocumentView.from(memory, request.content());
    }


    @PutMapping("/memory-documents/{id}")
    public DocumentView update(@PathVariable Long id, @Valid @RequestBody UpdateDocumentRequest request) {
        Memory memory = memories.reviseDocument(
            currentUser.require(),
            id,
            request.content(),
            request.expectedRevision());
        return DocumentView.from(memory, request.content());
    }


    @PostMapping("/memory-documents/{id}/archive")
    public DocumentSummaryView archive(@PathVariable Long id, @Valid @RequestBody PlaceDocumentRequest request) {
        return DocumentSummaryView.from(knowledge.placeKnowledgeDocument(currentUser.require(), id, request.expectedRevision(), true));
    }


    @PostMapping("/memory-documents/{id}/restore")
    public DocumentSummaryView restore(@PathVariable Long id, @Valid @RequestBody PlaceDocumentRequest request) {
        return DocumentSummaryView.from(knowledge.placeKnowledgeDocument(currentUser.require(), id, request.expectedRevision(), false));
    }


    /** 문서 폼에서 고를 collection 목록이다. */
    @GetMapping("/memory-collections")
    public List<CollectionView> collections() {
        return memories.collectionsFor(currentUser.require()).stream()
            .map(CollectionView::from)
            .toList();
    }
}
