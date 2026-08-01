package com.jyong.ai.document.model;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.util.List;

/** 模型专用的扁平输出协议，不允许模型决定最终大纲树结构。 */
public class DocumentSummaryModelResponse {
    @NotBlank(message = "docSummary 不能为空")
    @Size(max = 300, message = "docSummary 长度不能超过 300 个字符")
    private String docSummary;

    @NotNull(message = "sectionSummaries 不能为空")
    @Valid
    private List<GeneratedSectionSummary> sectionSummaries;

    public String getDocSummary() { return docSummary; }
    public void setDocSummary(String docSummary) { this.docSummary = docSummary; }
    public List<GeneratedSectionSummary> getSectionSummaries() { return sectionSummaries; }
    public void setSectionSummaries(List<GeneratedSectionSummary> sectionSummaries) {
        this.sectionSummaries = sectionSummaries;
    }
}
