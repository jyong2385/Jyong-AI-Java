package com.jyong.ai.document.model;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.util.List;

public class SectionNodeContent {
    @NotBlank(message = "sectionNodeId 不能为空")
    private String sectionNodeId;
    @NotNull(message = "contents 不能为空")
    private List<@NotNull(message = "切片内容不能为 null") String> contents;

    public String getSectionNodeId() { return sectionNodeId; }
    public void setSectionNodeId(String sectionNodeId) { this.sectionNodeId = sectionNodeId; }
    public List<String> getContents() { return contents; }
    public void setContents(List<String> contents) { this.contents = contents; }
}
