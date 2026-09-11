package com.jyong.ai.embedding;

import java.util.List;

/** 向量化模型客户端端口；具体供应商实现只需要处理一个切片批次。 */
public interface EmbeddingClient<T> {
    T embed(List<String> chunks) throws Exception;
}
