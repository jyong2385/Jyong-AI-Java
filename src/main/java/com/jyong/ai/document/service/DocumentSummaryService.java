package com.jyong.ai.document.service;

import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;

public interface DocumentSummaryService {
    DocumentSummaryResponse summarize(DocumentSummaryRequest request);
}
