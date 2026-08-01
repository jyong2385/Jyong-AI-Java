package com.jyong.ai.document.model;

import com.jyong.ai.structured.schema.JsonSchemaNullable;
import com.jyong.ai.structured.schema.JsonSchemaOptional;

/** 模型生成的单个节点摘要；内容合法性由宽松合并器逐项判断。 */
@JsonSchemaNullable
public class GeneratedSectionSummary {
    @JsonSchemaOptional
    @JsonSchemaNullable
    private String sectionNodeId;
    @JsonSchemaOptional
    @JsonSchemaNullable
    private String summary;

    public String getSectionNodeId() { return sectionNodeId; }
    public void setSectionNodeId(String sectionNodeId) { this.sectionNodeId = sectionNodeId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
}
