package com.platform.ticket.knowledge;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public class LlmDtos {

    /** Ollama /api/chat 请求体 */
    public static class ChatRequest {
        public String model;
        public List<Message> messages;
        public boolean stream = false;
        public Options options;

        public ChatRequest(String model, List<Message> messages, Options options) {
            this.model = model;
            this.messages = messages;
            this.options = options;
        }

        public static class Message {
            public String role;
            public String content;

            public Message(String role, String content) {
                this.role = role;
                this.content = content;
            }
        }

        public static class Options {
            @JsonProperty("num_predict")
            public Integer numPredict;
            @JsonProperty("temperature")
            public Double temperature;
        }
    }

    /** Ollama /api/chat 响应 */
    public static class ChatResponse {
        public String model;
        public Message message;
        public boolean done;
        @JsonProperty("total_duration")
        public Long totalDuration;
        @JsonProperty("prompt_eval_count")
        public Integer promptEvalCount;
        @JsonProperty("eval_count")
        public Integer evalCount;

        public static class Message {
            public String role;
            public String content;
        }
    }
}