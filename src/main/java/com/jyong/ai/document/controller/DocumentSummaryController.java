package com.jyong.ai.document.controller;

import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.service.DocumentSummaryService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;

@RestController
@RequestMapping("/api/ai")
public class DocumentSummaryController {
    private final DocumentSummaryService service;
    public DocumentSummaryController(DocumentSummaryService service) { this.service = service; }

    @PostMapping("/document-summary")
    public DocumentSummaryResponse summarize(@Valid @RequestBody DocumentSummaryRequest request) {
        return service.summarize(request);
    }
}
