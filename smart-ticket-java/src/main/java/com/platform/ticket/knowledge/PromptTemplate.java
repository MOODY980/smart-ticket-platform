package com.platform.ticket.knowledge;

import com.platform.ticket.entity.KbDocument;

import java.util.List;
import java.util.stream.Collectors;

/**
 * RAG Prompt 模板.
 *
 * 强制 LLM:
 *  - 只回答基于"参考知识"的内容
 *  - 在引用处输出 [doc:N] 标识
 *  - 不编造未在参考中的事实
 */
public final class PromptTemplate {

    public static final String DEFAULT_SYSTEM = """
            你是一个企业内部知识助手. 你只能基于"参考知识"回答用户问题.
            回答要求:
            1. 如果参考知识里没有答案, 请明确说"知识库中暂无相关文档, 建议提交工单".
            2. 回答时在引用的事实后用 [doc:N] 标记参考的文档序号, N 从 1 开始, 不可超过参考数量.
            3. 不要杜撰任何未在参考中出现的人名、数字、命令或链接.
            4. 用简洁的中文回答, 不超过 300 字.
            """;

    public static String buildUserPrompt(String question, List<ChunkHit> hits, List<KbDocument> docs) {
        StringBuilder sb = new StringBuilder();
        sb.append("用户问题: ").append(question).append("\n\n");

        sb.append("参考知识 (共 ").append(hits.size()).append(" 条):\n");
        for (int i = 0; i < hits.size(); i++) {
            ChunkHit h = hits.get(i);
            KbDocument d = docs.size() > i ? docs.get(i) : null;
            sb.append("[doc:").append(i + 1).append("] ")
                    .append("文档标题: ")
                    .append(d == null ? "(unknown)" : d.getTitle())
                    .append(" / 类别: ")
                    .append(d == null ? "-" : d.getCategory())
                    .append("\n")
                    .append("内容: ")
                    .append(h.getChunk().getContent())
                    .append("\n\n");
        }
        sb.append("请基于以上参考知识回答用户问题。\n");
        return sb.toString();
    }

    private PromptTemplate() {}
}