package com.jyong.ai.document.service;

import com.jyong.ai.document.model.DocumentSummaryModelResponse;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.model.GeneratedSectionSummary;
import com.jyong.ai.document.model.SectionNode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentSummaryMergerTests {
    private final DocumentSummaryMerger merger = new DocumentSummaryMerger();

    @Test
    void mergesPartialSummariesIntoADeepCopyOfOriginalTree() {
        DocumentSummaryRequest request = request();
        DocumentSummaryModelResponse generated = generated(
                item("root", "新的根摘要"));

        DocumentSummaryResponse result = merger.merge(request, generated);

        assertThat(result.getDocSummary()).isEqualTo("全文摘要");
        assertThat(result.getSectionTree()).isNotSameAs(request.getSectionTree());
        assertThat(result.getSectionTree().get(0)).isNotSameAs(request.getSectionTree().get(0));
        assertThat(result.getSectionTree().get(0).getSummary()).isEqualTo("新的根摘要");
        assertThat(result.getSectionTree().get(0).getChildren().get(0).getSummary()).isEmpty();
        assertThat(request.getSectionTree().get(0).getSummary()).isEqualTo("原根摘要");
    }

    @Test
    void acceptsEmptySummaryListAndKeepsExistingValues() {
        DocumentSummaryResponse result = merger.merge(request(), generated());
        assertThat(result.getSectionTree().get(0).getSummary()).isEqualTo("原根摘要");
        assertThat(result.getSectionTree().get(0).getChildren().get(0).getSummary()).isEmpty();
        assertThat(result.getSectionTree().get(0).getChildren().get(0)
                .getChildren().get(0).getSummary()).isEqualTo("叶子原摘要");
    }

    @Test
    void ignoresUnknownLeafBlankAndOverlongSummaries() {
        String overlong = new String(new char[201]).replace('\0', '字');
        DocumentSummaryResponse result = merger.merge(request(), generated(
                item("unknown", "未知摘要"),
                item("leaf", "不得覆盖叶子"),
                item(" ", "空ID"),
                item("branch", " "),
                item("branch", overlong),
                null));

        assertThat(result.getSectionTree().get(0).getChildren().get(0).getSummary()).isEmpty();
        assertThat(result.getSectionTree().get(0).getChildren().get(0)
                .getChildren().get(0).getSummary()).isEqualTo("叶子原摘要");
    }

    @Test
    void usesLastValidDuplicateWithoutLettingLaterInvalidValueEraseIt() {
        DocumentSummaryResponse result = merger.merge(request(), generated(
                item("branch", "第一版"), item("branch", "第二版"), item("branch", " ")));
        assertThat(result.getSectionTree().get(0).getChildren().get(0).getSummary()).isEqualTo("第二版");
    }

    private DocumentSummaryRequest request() {
        DocumentSummaryRequest request = new DocumentSummaryRequest();
        request.setSectionTree(Collections.singletonList(node("root", "根", "原根摘要",
                node("branch", "分支", "", node("leaf", "叶子", "叶子原摘要")))));
        request.setSectionNodeContents(Collections.emptyList());
        return request;
    }

    private DocumentSummaryModelResponse generated(GeneratedSectionSummary... summaries) {
        DocumentSummaryModelResponse response = new DocumentSummaryModelResponse();
        response.setDocSummary("全文摘要");
        response.setSectionSummaries(Arrays.asList(summaries));
        return response;
    }

    private GeneratedSectionSummary item(String id, String summary) {
        GeneratedSectionSummary item = new GeneratedSectionSummary();
        item.setSectionNodeId(id);
        item.setSummary(summary);
        return item;
    }

    private SectionNode node(String id, String title, String summary, SectionNode... children) {
        SectionNode node = new SectionNode();
        node.setSectionNodeId(id);
        node.setTitle(title);
        node.setSummary(summary);
        node.setChildren(Arrays.asList(children));
        return node;
    }
}
