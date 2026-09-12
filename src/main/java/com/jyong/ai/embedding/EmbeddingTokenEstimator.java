package com.jyong.ai.embedding;

/**
 * 估算一段切片提交给向量模型所消耗的输入 token 数。
 *
 * <p>不同模型的 tokenizer 不同，真实接入时应优先使用供应商 tokenizer；估算值宁可略大，
 * 也不能低估，否则动态组批可能超过模型单请求上限。</p>
 */
public interface EmbeddingTokenEstimator {
    long estimate(String text);
}
