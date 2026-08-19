package com.platform.ticket.knowledge;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 本地无 Ollama 时, 用 Mock 兜底, 让 RAG 引用校验链路可端到端验证.
 *
 * Mock 行为:
 *  - 遍历候选 chunks, 选择前 2 个, 把其内容合并成回答
 *  - 在引用处插入 [doc:N] 标记
 *
 * 启用: knowledge.mock.enabled=true
 *      (默认 false, 走 Ollama; 验证环境打开 true)
 */
@Slf4j
@Component
@Primary
@ConditionalOnProperty(prefix = "knowledge.mock", name = "enabled", havingValue = "true")
public class MockLlmClient implements LlmProvider {

    @Override
    public String chat(String system, String user) {
        log.info("[MockLlm] 收到 prompt 长度 {} 字符", user.length());

        // 简易解析候选: 从 "参考知识" 段提取 doc 序号与内容
        // 期待格式包含 "[doc:1] ... 内容: ..."
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "\\[doc:(\\d+)]\\s*文档标题:\\s*([^\\n]+?)\\s*/\\s*类别:\\s*([^\\n]+)\\s*\\n\\s*内容:\\s*([^\\n]+)");
        java.util.regex.Matcher m = p.matcher(user);
        StringBuilder body = new StringBuilder();
        int picked = 0;
        while (m.find() && picked < 2) {
            int n = Integer.parseInt(m.group(1));
            String title = m.group(2).trim();
            String content = m.group(4).trim();
            if (picked == 0) body.append("根据知识库检索结果, 回答如下:\n\n");
            body.append("[参考").append(n).append("] ");
            body.append(title).append(": ");
            body.append(content).append(" ");
            body.append("[doc:").append(n).append("]\n\n");
            picked++;
        }
        if (picked == 0) {
            return "知识库中暂无相关文档, 建议提交工单。";
        }
        return body.toString().trim();
    }

    @Override
    public String modelName() {
        return "mock-llm";
    }
}