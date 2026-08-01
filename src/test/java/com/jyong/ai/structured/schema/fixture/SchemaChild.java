package com.jyong.ai.structured.schema.fixture;

import javax.validation.constraints.NotBlank;

public class SchemaChild {
    @NotBlank
    private String name;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
