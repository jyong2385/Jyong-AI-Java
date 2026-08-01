package com.jyong.ai.document.validation;

import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.model.SectionNode;
import com.jyong.ai.document.model.SectionNodeContent;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentSummaryValidatorTests {

    private final DocumentSummaryValidator validator = new DocumentSummaryValidator();

    @Test
    void acceptsValidMultiRootTree() {
        DocumentSummaryRequest request = request(
                node("root-1", "第一章", "", node("leaf-1", "第一节", "叶子摘要")),
                node("root-2", "第二章", "", node("leaf-2", "第二节", "叶子摘要二")));
        request.setSectionNodeContents(Collections.singletonList(content("root-1", "章正文")));
        assertThatCode(() -> validator.validateRequest(request)).doesNotThrowAnyException();
    }

    @Test
    void rejectsDuplicateNodeIds() {
        DocumentSummaryRequest request = request(node("same", "一", "摘要"), node("same", "二", "摘要"));
        assertInvalid(request, "sectionNodeId 必须唯一");
    }

    @Test
    void rejectsDuplicateContentIds() {
        DocumentSummaryRequest request = request(node("leaf", "叶子", "摘要"));
        request.setSectionNodeContents(Arrays.asList(content("leaf", "A"), content("leaf", "B")));
        assertInvalid(request, "同一节点只能有一组正文切片");
    }

    @Test
    void rejectsUnknownContentNode() {
        DocumentSummaryRequest request = request(node("leaf", "叶子", "摘要"));
        request.setSectionNodeContents(Collections.singletonList(content("unknown", "A")));
        assertInvalid(request, "正文切片引用了不存在的节点");
    }

    @Test
    void rejectsBlankLeafSummary() {
        assertInvalid(request(node("leaf", "叶子", "  ")), "叶子节点必须提供已有摘要");
    }

    @Test
    void rejectsNullElementsInsteadOfThrowingNullPointerException() {
        assertInvalid(request((SectionNode) null), "大纲树不能包含空节点");

        DocumentSummaryRequest nullContent = request(node("leaf", "叶子", "摘要"));
        nullContent.setSectionNodeContents(Collections.singletonList(null));
        assertInvalid(nullContent, "正文切片列表不能包含空项");

        DocumentSummaryRequest nullChild = request(node("root", "根", "", (SectionNode) null));
        assertInvalid(nullChild, "大纲树不能包含空节点");
    }

    @Test
    void rejectsChangedOutputStructureAndSummaries() {
        DocumentSummaryRequest input = request(node("root", "根", "", node("leaf", "叶", "原摘要")));
        DocumentSummaryResponse changedLeaf = response(node("root", "根", "父摘要", node("leaf", "叶", "已修改")));
        assertThatThrownBy(() -> validator.validateResponse(input, changedLeaf)).isInstanceOf(RuntimeException.class);

        DocumentSummaryResponse changedId = response(node("other", "根", "父摘要", node("leaf", "叶", "原摘要")));
        assertThatThrownBy(() -> validator.validateResponse(input, changedId)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void rejectsOverlongGeneratedSummary() {
        DocumentSummaryRequest input = request(node("root", "根", "", node("leaf", "叶", "原摘要")));
        String longText = new String(new char[201]).replace('\0', '字');
        DocumentSummaryResponse output = response(node("root", "根", longText, node("leaf", "叶", "原摘要")));
        assertThatThrownBy(() -> validator.validateResponse(input, output)).isInstanceOf(RuntimeException.class);
    }

    private DocumentSummaryResponse response(SectionNode... nodes) {
        DocumentSummaryResponse response = new DocumentSummaryResponse();
        response.setDocSummary("文档摘要"); response.setSectionTree(Arrays.asList(nodes));
        return response;
    }

    private void assertInvalid(DocumentSummaryRequest request, String message) {
        assertThatThrownBy(() -> validator.validateRequest(request))
                .isInstanceOf(InvalidDocumentSummaryRequestException.class)
                .hasMessage(message);
    }

    private DocumentSummaryRequest request(SectionNode... nodes) {
        DocumentSummaryRequest request = new DocumentSummaryRequest();
        request.setSectionTree(Arrays.asList(nodes));
        request.setSectionNodeContents(Collections.emptyList());
        return request;
    }

    private SectionNode node(String id, String title, String summary, SectionNode... children) {
        SectionNode node = new SectionNode();
        node.setSectionNodeId(id); node.setTitle(title); node.setSummary(summary);
        node.setChildren(Arrays.asList(children));
        return node;
    }

    private SectionNodeContent content(String id, String value) {
        SectionNodeContent content = new SectionNodeContent();
        content.setSectionNodeId(id); content.setContents(Collections.singletonList(value));
        return content;
    }
}
