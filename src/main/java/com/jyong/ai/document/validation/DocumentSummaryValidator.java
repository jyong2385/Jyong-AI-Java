package com.jyong.ai.document.validation;

import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.model.SectionNode;
import com.jyong.ai.document.model.SectionNodeContent;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Objects;
import com.jyong.ai.document.exception.DocumentSummaryGenerationException;

@Component
public class DocumentSummaryValidator {
    public void validateRequest(DocumentSummaryRequest request) {
        Set<String> nodeIds = new HashSet<>();
        for (SectionNode root : request.getSectionTree()) collect(root, nodeIds);
        Set<String> contentIds = new HashSet<>();
        for (SectionNodeContent content : request.getSectionNodeContents()) {
            if (content == null) fail("正文切片列表不能包含空项");
            if (!contentIds.add(content.getSectionNodeId())) fail("同一节点只能有一组正文切片");
            if (!nodeIds.contains(content.getSectionNodeId())) fail("正文切片引用了不存在的节点");
        }
    }

    public void validateResponse(DocumentSummaryRequest input, DocumentSummaryResponse output) {
        if (output == null || !validText(output.getDocSummary(), 300) || output.getSectionTree() == null) invalidOutput();
        compareLists(input.getSectionTree(), output.getSectionTree());
    }

    private void compareLists(List<SectionNode> input, List<SectionNode> output) {
        if (input == null || output == null || input.size() != output.size()) invalidOutput();
        for (int i = 0; i < input.size(); i++) compare(input.get(i), output.get(i));
    }

    private void compare(SectionNode input, SectionNode output) {
        if (output == null || !Objects.equals(input.getSectionNodeId(), output.getSectionNodeId())
                || !Objects.equals(input.getTitle(), output.getTitle())) invalidOutput();
        boolean leaf = input.getChildren().isEmpty();
        if (leaf) {
            if (!Objects.equals(input.getSummary(), output.getSummary())) invalidOutput();
        } else if (!validText(output.getSummary(), 200)) invalidOutput();
        compareLists(input.getChildren(), output.getChildren());
    }

    private boolean validText(String value, int maximum) {
        return StringUtils.hasText(value) && value.codePointCount(0, value.length()) <= maximum;
    }

    private void invalidOutput() {
        throw new DocumentSummaryGenerationException("AI 返回的文档摘要不符合结构约束");
    }

    private void collect(SectionNode node, Set<String> ids) {
        if (node == null) fail("大纲树不能包含空节点");
        if (!ids.add(node.getSectionNodeId())) fail("sectionNodeId 必须唯一");
        if (node.getChildren().isEmpty() && !StringUtils.hasText(node.getSummary())) {
            fail("叶子节点必须提供已有摘要");
        }
        for (SectionNode child : node.getChildren()) collect(child, ids);
    }

    private void fail(String message) { throw new InvalidDocumentSummaryRequestException(message); }
}
