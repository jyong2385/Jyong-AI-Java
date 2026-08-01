package com.jyong.ai.document.model;

import java.util.List;

public class DocumentSummaryResponse {
    private String docSummary;
    private List<SectionNode> sectionTree;

    public String getDocSummary() { return docSummary; }
    public void setDocSummary(String docSummary) { this.docSummary = docSummary; }
    public List<SectionNode> getSectionTree() { return sectionTree; }
    public void setSectionTree(List<SectionNode> sectionTree) { this.sectionTree = sectionTree; }
}
