package com.algologs.llm;

import com.algologs.config.AnalysisProperties;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * {@link LlmClient} backed by Google Gemini through a LangChain4j AI Service. The return type
 * {@link LlmInsight} makes LangChain4j derive a JSON schema from the records and send it as the
 * response format (structured output).
 *
 * <p>Only created when {@code algologs.llm.api-key} is set, so the application (and tests) start
 * without a key; {@link LlmInsightService} then reports the LLM as unavailable.
 */
@Component
@ConditionalOnExpression("!'${algologs.llm.api-key:}'.isBlank()")
public class GeminiLlmClient implements LlmClient {

    /** LangChain4j AI Service: one structured-output call. */
    interface InsightExtractor {
        @SystemMessage(Prompts.SYSTEM_MESSAGE)
        @UserMessage("{{message}}")
        LlmInsight analyze(@V("message") String message);
    }

    private final InsightExtractor extractor;

    @Autowired
    public GeminiLlmClient(AnalysisProperties properties) {
        this(GoogleAiGeminiChatModel.builder()
                .apiKey(properties.llm().apiKey())
                .modelName(properties.llm().model())
                .temperature(properties.llm().temperature())
                .timeout(properties.llm().timeout())
                .maxRetries(0) // the 20 s budget leaves no room for retries
                .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
                .build());
    }

    /** Visible for tests: wire the AI Service over any {@link ChatModel}. */
    GeminiLlmClient(ChatModel chatModel) {
        this.extractor = AiServices.builder(InsightExtractor.class).chatModel(chatModel).build();
    }

    @Override
    public LlmInsight analyze(String code, String parameterTypes, String algorithmTypeHint) {
        // Rendered by Prompts and bound as one opaque variable: LangChain4j does not re-scan
        // substituted values, so user code containing "{{...}}" is sent literally.
        return extractor.analyze(Prompts.userMessage(code, parameterTypes, algorithmTypeHint));
    }
}
