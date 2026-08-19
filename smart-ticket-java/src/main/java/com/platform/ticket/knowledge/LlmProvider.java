package com.platform.ticket.knowledge;

public interface LlmProvider {

    /**
     * 调用 LLM chat 补全接口.
     *
     * @param system 系统提示 (角色约束)
     * @param user   用户问题 + 上下文
     * @return LLM 原始回复
     */
    String chat(String system, String user);

    /** 当前 LLM 模型标识, 写入引用日志与响应 */
    String modelName();
}