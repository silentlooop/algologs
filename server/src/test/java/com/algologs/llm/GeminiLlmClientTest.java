package com.algologs.llm;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.json.JsonEnumSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Checks the LangChain4j AI Service wiring against a stub model; no network call is made. */
class GeminiLlmClientTest {

    private static final String RESPONSE_JSON =
            """
            {"algorithmName":"Bubble Sort","category":"SORTING",
             "expected":{"best":"O_N2","average":"O_N2","worst":"O_N2","space":"O_1"},
             "optimized":{"best":"O_N","average":"O_N_LOG_N","worst":"O_N_LOG_N","space":"O_1"},
             "hint":"Use a divide-and-conquer sort.","confidence":0.92}
            """;

    /** Records the request and answers with a canned JSON body. */
    private static final class StubModel implements ChatModel {
        ChatRequest request;

        @Override
        public ChatResponse doChat(ChatRequest request) {
            this.request = request;
            return ChatResponse.builder().aiMessage(AiMessage.from(RESPONSE_JSON)).build();
        }

        @Override
        public Set<Capability> supportedCapabilities() {
            return Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
        }
    }

    @Test
    void sendsFixedMessagesAndJsonSchema_andParsesTheRecord() {
        StubModel model = new StubModel();
        String code = "public class BubbleSort { void solve(int[] a) { new java.util.HashMap<>() {{ }}; } }";

        LlmInsight insight = new GeminiLlmClient(model).analyze(code, "int[]", "Sorting");

        assertThat(insight).isEqualTo(new LlmInsight(
                "Bubble Sort",
                Category.SORTING,
                LlmTestData.BUBBLE_EXPECTED,
                LlmTestData.BUBBLE_OPTIMIZED,
                "Use a divide-and-conquer sort.",
                0.92));

        List<ChatMessage> messages = model.request.messages();
        assertThat(messages).hasSize(2);
        assertThat(((SystemMessage) messages.get(0)).text()).isEqualTo(Prompts.SYSTEM_MESSAGE);
        assertThat(((UserMessage) messages.get(1)).singleText())
                .isEqualTo(Prompts.userMessage(code, "int[]", "Sorting"));

        ResponseFormat format = model.request.responseFormat();
        assertThat(format.type()).isEqualTo(ResponseFormatType.JSON);
        JsonObjectSchema root = (JsonObjectSchema) format.jsonSchema().rootElement();
        assertThat(root.properties())
                .containsOnlyKeys("algorithmName", "category", "expected", "optimized", "hint", "confidence");
        JsonObjectSchema expected = (JsonObjectSchema) root.properties().get("expected");
        assertThat(expected.properties()).containsOnlyKeys("best", "average", "worst", "space");
        assertThat(((JsonEnumSchema) expected.properties().get("worst")).enumValues())
                .containsExactly("O_1", "O_LOG_N", "O_N", "O_N_LOG_N", "O_N2", "O_N3", "O_2N");
    }
}
