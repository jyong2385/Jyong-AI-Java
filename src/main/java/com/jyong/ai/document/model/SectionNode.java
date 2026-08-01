package com.jyong.ai.document.model;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.util.List;

public class SectionNode {
    @NotBlank(message = "sectionNodeId 不能为空")
    private String sectionNodeId;
    @NotBlank(message = "title 不能为空")
    private String title;
    private String summary;
    @NotNull(message = "children 不能为空")
    @Valid
    private List<SectionNode> children;

    public String getSectionNodeId() { return sectionNodeId; }
    public void setSectionNodeId(String sectionNodeId) { this.sectionNodeId = sectionNodeId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public List<SectionNode> getChildren() { return children; }
    public void setChildren(List<SectionNode> children) { this.children = children; }
}
