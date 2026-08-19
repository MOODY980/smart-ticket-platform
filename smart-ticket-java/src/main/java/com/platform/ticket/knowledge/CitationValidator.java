package com.platform.ticket.knowledge;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 引用校验器:
 *
 * LLM 提示中要求它输出 [doc:N] 格式的引用标识 (N = 候选 chunk 序号, 从 1 开始).
 * 后端解析这些标识, 与检索到的候选集合做白名单校验, 丢弃伪造或越界引用.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CitationValidator {

    /** 形如 [doc:1] [doc:2] */
    private static final Pattern CITE = Pattern.compile("\\[doc:(\\d+)]");

    /**
     * @param llmAnswer LLM 原始回答
     * @param candidateCount 本次检索返回的候选 chunk 数量 (用于越界校验)
     * @return 合法的引用序号列表 (从 1 开始, 去掉越界与重复)
     */
    public java.util.List<Integer> extract(String llmAnswer, int candidateCount) {
        if (llmAnswer == null || llmAnswer.isEmpty()) return java.util.List.of();
        Matcher m = CITE.matcher(llmAnswer);
        java.util.Set<Integer> set = new java.util.LinkedHashSet<>();
        while (m.find()) {
            try {
                int n = Integer.parseInt(m.group(1));
                if (n >= 1 && n <= candidateCount) {
                    set.add(n);
                } else {
                    log.warn("引用序号越界: doc={} 候选数={}", n, candidateCount);
                }
            } catch (NumberFormatException ignore) {}
        }
        return new java.util.ArrayList<>(set);
    }

    /** 移除 LLM 输出中的 [doc:N] 标记, 返回纯净文本 */
    public String stripMarkers(String text) {
        if (text == null) return "";
        return text.replaceAll("\\[doc:\\d+]", "").trim();
    }
}