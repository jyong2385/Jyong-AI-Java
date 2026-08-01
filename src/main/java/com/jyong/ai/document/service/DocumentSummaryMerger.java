package com.jyong.ai.document.service;

import com.jyong.ai.document.model.DocumentSummaryModelResponse;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.model.GeneratedSectionSummary;
import com.jyong.ai.document.model.SectionNode;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 将模型返回的部分节点摘要安全地合并到原始大纲树副本。 */
@Component
public class DocumentSummaryMerger {

    public DocumentSummaryResponse merge(DocumentSummaryRequest request,
                                         DocumentSummaryModelResponse modelResponse) {
        Map<String, String> generated = collectValidSummaries(modelResponse.getSectionSummaries());
        List<SectionNode> mergedTree = new ArrayList<>();
        for (SectionNode root : request.getSectionTree()) {
            mergedTree.add(copyAndMerge(root, generated));
        }
        DocumentSummaryResponse response = new DocumentSummaryResponse();
        response.setDocSummary(modelResponse.getDocSummary());
        response.setSectionTree(mergedTree);
        return response;
    }

    private Map<String, String> collectValidSummaries(List<GeneratedSectionSummary> summaries) {
        Map<String, String> valid = new HashMap<>();
        if (summaries == null) return valid;
        for (GeneratedSectionSummary item : summaries) {
            if (item == null || !StringUtils.hasText(item.getSectionNodeId())
                    || !validSummary(item.getSummary())) {
                // 单个节点数据不完整时直接忽略，不能影响全文摘要和其他有效节点。
                continue;
            }
            // 顺序覆盖使最后一个合法结果生效；后续非法值不会清除已经收集的摘要。
            valid.put(item.getSectionNodeId(), item.getSummary());
        }
        return valid;
    }

    private SectionNode copyAndMerge(SectionNode source, Map<String, String> generated) {
        SectionNode copy = new SectionNode();
        copy.setSectionNodeId(source.getSectionNodeId());
        copy.setTitle(source.getTitle());

        List<SectionNode> sourceChildren = source.getChildren() == null
                ? Collections.<SectionNode>emptyList() : source.getChildren();
        List<SectionNode> copiedChildren = new ArrayList<>();
        for (SectionNode child : sourceChildren) copiedChildren.add(copyAndMerge(child, generated));
        copy.setChildren(copiedChildren);

        if (sourceChildren.isEmpty()) {
            // 叶子摘要是调用方已经确认的内容，任何模型结果都不得覆盖。
            copy.setSummary(source.getSummary());
        } else {
            String generatedSummary = generated.get(source.getSectionNodeId());
            copy.setSummary(generatedSummary == null ? source.getSummary() : generatedSummary);
        }
        return copy;
    }

    private boolean validSummary(String summary) {
        return StringUtils.hasText(summary)
                && summary.codePointCount(0, summary.length()) <= 200;
    }
}
