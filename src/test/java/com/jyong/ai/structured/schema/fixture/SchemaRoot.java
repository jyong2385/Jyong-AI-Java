package com.jyong.ai.structured.schema.fixture;

import javax.validation.Valid;
import javax.validation.constraints.Size;
import java.util.List;
import java.util.Map;

public class SchemaRoot {
    private String title;
    private Status status;
    @Valid
    private SchemaChild child;
    @Valid
    @Size(min = 1, max = 3)
    private List<SchemaRoot> children;
    private Map<String, Integer> scores;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public SchemaChild getChild() { return child; }
    public void setChild(SchemaChild child) { this.child = child; }
    public List<SchemaRoot> getChildren() { return children; }
    public void setChildren(List<SchemaRoot> children) { this.children = children; }
    public Map<String, Integer> getScores() { return scores; }
    public void setScores(Map<String, Integer> scores) { this.scores = scores; }

    public enum Status { DRAFT, READY }
}
