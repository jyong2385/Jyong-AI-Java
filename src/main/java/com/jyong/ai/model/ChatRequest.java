package com.jyong.ai.model;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

public class ChatRequest {

    @NotBlank(message = "message 不能为空")
    @Size(max = 4000, message = "message 长度不能超过 4000 个字符")
    private String message;

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
