package com.jyong.ai.document.model;

import javax.validation.Valid;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.util.List;

public class DocumentSummaryRequest {
    @NotNull(message = "sectionTree 不能为空")
    @Size(min = 1, message = "sectionTree 至少包含一个根节点")
    @Valid
    private List<SectionNode> sectionTree;
    @NotNull(message = "sectionNodeContents 不能为空")
    @Valid
    private List<SectionNodeContent> sectionNodeContents;

    public List<SectionNode> getSectionTree() { return sectionTree; }
    public void setSectionTree(List<SectionNode> sectionTree) { this.sectionTree = sectionTree; }
    public List<SectionNodeContent> getSectionNodeContents() { return sectionNodeContents; }
    public void setSectionNodeContents(List<SectionNodeContent> sectionNodeContents) { this.sectionNodeContents = sectionNodeContents; }
}
