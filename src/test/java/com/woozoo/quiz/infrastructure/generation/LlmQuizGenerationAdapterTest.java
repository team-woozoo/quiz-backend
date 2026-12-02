package com.woozoo.quiz.infrastructure.generation;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.domain.SourceScope;
import com.woozoo.quiz.quiz.port.AssignedConcept;
import com.woozoo.quiz.quiz.port.GeneratedOption;
import com.woozoo.quiz.quiz.port.GeneratedQuestion;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.woozoo.quiz.quiz.port.SourceChunk;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.io.ClassPathResource;

import java.time.Duration;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

// 게이트웨이를 부르지 않고, 응답을 정해 둔 ChatModel 로 어댑터가 보내는 것과 받은 것을 다루는 방식을 본다
class LlmQuizGenerationAdapterTest {

    private static final QuizGenerationRequest REQUEST = requestOf(SourceScope.GROUNDED);

    private static QuizGenerationRequest requestOf(SourceScope scope) {
        return QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다.")),
                QuizFormat.OX, Difficulty.NORMAL, 1, Map.of(),
                List.of(new AssignedConcept(1, "TCP", "연결 지향 프로토콜이다.", List.of(1), List.of(), 0,
                        EnumSet.of(CognitiveType.REMEMBER))), scope);
    }

    // 게이트웨이가 돌려주는 모양 그대로다. 필드 이름은 GeneratedQuiz 레코드에서 만든 스키마를 따른다
    private static final String QUIZ_JSON = """
            {"questions": [{
              "conceptNo": 1,
              "content": "TCP는 연결 지향이다.",
              "sourceQuote": "TCP는 연결 지향 프로토콜이다.",
              "cognitiveType": "REMEMBER",
              "explanation": "자료에 그대로 나온다.",
              "options": [{"content": "O", "isCorrect": true}, {"content": "X", "isCorrect": false}],
              "sourceChunkSeq": 1
            }]}
            """;

    // 받은 Prompt 를 남기고 정해 둔 응답을 준다.
    // ChatClient 는 모델의 getOptions() 가 구조화 출력을 지원하는 옵션일 때만 스키마를 response_format 으로 보내고,
    // 아니면 형식 안내를 user 메시지 뒤에 글로 붙인다. 실제 OpenAiChatModel 처럼 OpenAI 옵션을 줘야 같은 경로를 탄다
    static class StubChatModel implements ChatModel {

        private final Function<Prompt, ChatResponse> answer;
        Prompt received;

        StubChatModel(Function<Prompt, ChatResponse> answer) {
            this.answer = answer;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            this.received = prompt;
            return answer.apply(prompt);
        }

        @Override
        public ChatOptions getOptions() {
            return OpenAiChatOptions.builder().build();
        }
    }

    private static final int MAX_TOKENS = 1000;
    private static final Duration WARMUP_TIMEOUT = Duration.ofSeconds(20);

    private static ChatResponse respond(String text) {
        return respond(text, 50);
    }

    private static ChatResponse respond(String text, int outputTokens) {
        return new ChatResponse(
                List.of(new Generation(new AssistantMessage(text))),
                ChatResponseMetadata.builder().usage(new DefaultUsage(100, outputTokens)).build());
    }

    private static LlmQuizGenerationAdapter adapterWith(ChatModel chatModel) {
        return adapterWith(chatModel, "");
    }

    private static LlmQuizGenerationAdapter adapterWith(ChatModel chatModel, String reasoningEffort) {
        return new LlmQuizGenerationAdapter(ChatClient.builder(chatModel),
                new ClassPathResource("prompts/quiz-generation-system.md"),
                new ClassPathResource("prompts/quiz-extended-generation-system.md"),
                reasoningEffort, Duration.ofSeconds(300), MAX_TOKENS, WARMUP_TIMEOUT,
                new ClassPathResource("prompts/types/remember.md"),
                new ClassPathResource("prompts/types/understand.md"),
                new ClassPathResource("prompts/types/apply.md"),
                new ClassPathResource("prompts/types/analyze.md"),
                new ClassPathResource("prompts/types/evaluate.md"));
    }

    @Test
    void 응답_JSON_을_GeneratedQuiz_로_바꾼다() {
        GeneratedQuiz quiz = adapterWith(new StubChatModel(prompt -> respond(QUIZ_JSON))).generateQuiz(REQUEST);

        assertThat(quiz.questions()).singleElement().satisfies(question -> {
            assertThat(question.conceptNo()).isEqualTo(1);
            assertThat(question.cognitiveType()).isEqualTo(CognitiveType.REMEMBER);
            assertThat(question.sourceChunkSeq()).isEqualTo(1);
            // record 의 isCorrect 가 스키마와 같은 이름으로 읽혀야 정답이 남는다
            assertThat(question.options()).extracting(GeneratedOption::content, GeneratedOption::isCorrect)
                    .containsExactly(tuple("O", true), tuple("X", false));
        });
    }

    // 캐시 경계가 자료 메시지(1번)를 가리키므로 순서가 바뀌면 안 된다
    @Test
    void system_프롬프트_자료_개념과_조건을_차례로_보낸다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel).generateQuiz(REQUEST);

        QuizGenerationUserMessage.Parts parts = QuizGenerationUserMessage.from(REQUEST);
        assertThat(chatModel.received.getInstructions())
                .extracting(Message::getMessageType)
                .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.USER);
        assertThat(chatModel.received.getInstructions())
                .extracting(Message::getText)
                .satisfies(texts -> {
                    assertThat(texts.get(0)).contains("학습용 퀴즈를 만드는 출제자");
                    assertThat(texts.get(1)).isEqualTo(parts.material());
                    assertThat(texts.get(2)).isEqualTo(parts.instructions());
                });
    }

    @Test
    void 근거_문제는_근거_문제_프롬프트로_보낸다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel).generateQuiz(requestOf(SourceScope.GROUNDED));

        assertThat(chatModel.received.getSystemMessage().getText())
                .contains("학습용 퀴즈를 만드는 출제자")
                .doesNotContain("심화 문제를 만드는 출제자");
    }

    // 난이도가 아니라 요청의 문제 종류로 고른다. 어떤 종류로 낼지는 애플리케이션이 정한다
    @Test
    void 심화_문제는_심화_문제_프롬프트로_보낸다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel).generateQuiz(requestOf(SourceScope.EXTENDED));

        assertThat(chatModel.received.getSystemMessage().getText())
                .contains("심화 문제를 만드는 출제자")
                .doesNotContain("학습용 퀴즈를 만드는 출제자");
    }

    // 정하지 않으면 Spring AI 가 호출마다 60초를 붙여, 설정한 타임아웃이 먹지 않는다
    @Test
    void 설정한_타임아웃을_호출_옵션에_담는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel).generateQuiz(REQUEST);

        assertThat(chatModel.received.getOptions()).isInstanceOfSatisfying(OpenAiChatOptions.class,
                options -> assertThat(options.getTimeout()).isEqualTo(Duration.ofSeconds(300)));
    }

    @Test
    void 추론_수준을_정하면_생성_요청에_담는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel, "high").generateQuiz(REQUEST);

        assertThat(chatModel.received.getOptions()).isInstanceOfSatisfying(OpenAiChatOptions.class,
                options -> assertThat(options.getReasoningEffort()).isEqualTo("high"));
    }

    private static QuizGenerationRequest requestWithCounts(Map<CognitiveType, Integer> counts) {
        return requestWithCounts(counts, SourceScope.GROUNDED);
    }

    private static QuizGenerationRequest requestWithCounts(Map<CognitiveType, Integer> counts, SourceScope scope) {
        return QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다.")),
                QuizFormat.OX, Difficulty.NORMAL, counts.values().stream().mapToInt(Integer::intValue).sum(), counts,
                List.of(new AssignedConcept(1, "TCP", "연결 지향 프로토콜이다.", List.of(1), List.of(), 0,
                        EnumSet.allOf(CognitiveType.class))), scope);
    }

    private static String instructionsSent(StubChatModel chatModel) {
        return chatModel.received.getInstructions().get(2).getText();
    }

    // 이해만 내는 몫에는 이해 지시를 개념과 조건 뒤, 메시지 맨 끝에 붙인다. 자료 메시지는 그대로라 캐시도 그대로다
    @Test
    void 이해만_내는_몫에는_이해_지시를_개념과_조건_뒤에_붙인다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));
        QuizGenerationRequest request = requestWithCounts(Map.of(CognitiveType.UNDERSTAND, 2));

        adapterWith(chatModel).generateQuiz(request);

        QuizGenerationUserMessage.Parts parts = QuizGenerationUserMessage.from(request);
        assertThat(instructionsSent(chatModel))
                .startsWith(parts.instructions() + "\n<type_rules>\n이 호출은 UNDERSTAND 문제를 낸다.")
                .endsWith("</type_rules>\n");
        assertThat(chatModel.received.getInstructions().get(1).getText()).isEqualTo(parts.material());
    }

    @Test
    void 다섯_유형의_몫마다_그_유형의_지시를_붙인다() {
        for (CognitiveType type : CognitiveType.values()) {
            StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

            adapterWith(chatModel).generateQuiz(requestWithCounts(Map.of(type, 1)));

            assertThat(instructionsSent(chatModel)).contains("<type_rules>\n이 호출은 " + type.name() + " 문제를 낸다.");
        }
    }

    // 심화 프롬프트는 유형 기준을 스스로 갖고 있다. 근거 문제용 지시를 붙이면 두 기준이 섞인다
    @Test
    void 심화_문제의_몫에는_붙이지_않는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));
        QuizGenerationRequest request = requestWithCounts(Map.of(CognitiveType.ANALYZE, 2), SourceScope.EXTENDED);

        adapterWith(chatModel).generateQuiz(request);

        assertThat(instructionsSent(chatModel)).isEqualTo(QuizGenerationUserMessage.from(request).instructions());
    }

    // 낮은 유형으로 바로 내려가면 재료가 적은 자료에서 기억으로 몰린다. 기억 몫이 아니면 기억은 마지막에만 둔다
    @Test
    void 기억이_아닌_몫의_지시는_다른_유형을_먼저_찾고_기억을_마지막에_둔다() {
        for (CognitiveType type : List.of(CognitiveType.UNDERSTAND, CognitiveType.APPLY,
                CognitiveType.ANALYZE, CognitiveType.EVALUATE)) {
            StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

            adapterWith(chatModel).generateQuiz(requestWithCounts(Map.of(type, 1)));

            assertThat(instructionsSent(chatModel)).contains("어느 것도 성립하지 않을 때만 REMEMBER 로 낸다");
        }
    }

    // 나누지 않은 요청은 여러 유형을 함께 내므로 한 유형의 지시를 붙이지 않는다
    @Test
    void 여러_유형을_함께_내는_요청에는_붙이지_않는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 1);
        counts.put(CognitiveType.UNDERSTAND, 1);
        QuizGenerationRequest request = requestWithCounts(counts);

        adapterWith(chatModel).generateQuiz(request);

        assertThat(instructionsSent(chatModel)).doesNotContain("<type_rules>");
    }

    // 게이트웨이(LiteLLM)가 두 번째 메시지(자료)에 캐시 표시를 붙이게 한다
    @Test
    void 생성_호출에_자료까지_캐시하라는_표시를_담는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel).generateQuiz(REQUEST);

        assertThat(chatModel.received.getOptions()).isInstanceOfSatisfying(OpenAiChatOptions.class,
                options -> assertThat(options.getExtraBody()).isEqualTo(Map.of("cache_control_injection_points",
                        List.of(Map.of("location", "message", "index", 1)))));
    }

    // 생성 호출과 앞부분(프롬프트와 자료)이 글자 그대로 같아야 몫들이 예열한 캐시를 읽는다
    @Test
    void 예열은_생성_호출과_같은_프롬프트와_자료를_보내고_세_번째_메시지만_다르다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));
        LlmQuizGenerationAdapter adapter = adapterWith(chatModel);

        adapter.generateQuiz(REQUEST);
        List<Message> generation = chatModel.received.getInstructions();
        adapter.warmup(REQUEST);
        List<Message> warmup = chatModel.received.getInstructions();

        assertThat(warmup).extracting(Message::getMessageType)
                .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.USER);
        assertThat(warmup.get(0).getText()).isEqualTo(generation.get(0).getText());
        assertThat(warmup.get(1).getText()).isEqualTo(generation.get(1).getText());
        assertThat(warmup.get(2).getText()).isNotEqualTo(generation.get(2).getText());
    }

    // 출력은 1토큰으로 막고, 몫들이 기다리므로 짧은 타임아웃을 쓴다. 캐시 표시도 빠지지 않아야 한다
    @Test
    void 예열은_출력_1토큰과_예열_타임아웃과_캐시_표시로_보낸다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond("", 1));

        adapterWith(chatModel).warmup(REQUEST);

        assertThat(chatModel.received.getOptions()).isInstanceOfSatisfying(OpenAiChatOptions.class, options -> {
            assertThat(options.getMaxTokens()).isEqualTo(1);
            assertThat(options.getTimeout()).isEqualTo(WARMUP_TIMEOUT);
            assertThat(options.getExtraBody()).containsKey("cache_control_injection_points");
        });
    }

    // 게이트웨이가 응답 형식의 스키마를 도구 정의로 바꿔 프롬프트보다 앞에 둔다. 스키마가 다르거나 없으면
    // 캐시할 앞부분이 맨 처음부터 달라져, 몫들이 예열한 캐시를 읽지 못한다
    @Test
    void 예열은_생성_호출과_같은_응답_형식을_보낸다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));
        LlmQuizGenerationAdapter adapter = adapterWith(chatModel);

        adapter.generateQuiz(REQUEST);
        OpenAiChatModel.ResponseFormat generation = ((OpenAiChatOptions) chatModel.received.getOptions()).getResponseFormat();
        adapter.warmup(REQUEST);
        OpenAiChatModel.ResponseFormat warmup = ((OpenAiChatOptions) chatModel.received.getOptions()).getResponseFormat();

        assertThat(warmup).isNotNull();
        assertThat(warmup.getType()).isEqualTo(generation.getType());
        assertThat(warmup.getJsonSchema()).isEqualTo(generation.getJsonSchema());
    }

    // 1토큰 응답은 JSON 이 될 수 없다. 해석하지 못해도 예열은 성공으로 끝나야 한다
    @Test
    void 예열의_1토큰_응답을_해석하지_못해도_예외를_던지지_않는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond("{", 1));

        adapterWith(chatModel).warmup(REQUEST);
    }

    // 예열이 실패해도 몫들은 캐시 없이 가면 되므로 생성을 막지 않는다
    @Test
    void 예열이_실패해도_예외를_던지지_않는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> {
            throw new IllegalStateException("게이트웨이 오류");
        });

        adapterWith(chatModel).warmup(REQUEST);
    }

    // 비워 두면 게이트웨이의 기본값을 쓴다
    @Test
    void 추론_수준을_비워_두면_보내지_않는다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel, "").generateQuiz(REQUEST);

        assertThat(chatModel.received.getOptions()).isInstanceOfSatisfying(OpenAiChatOptions.class,
                options -> assertThat(options.getReasoningEffort()).isNull());
    }

    // 프롬프트에 형식을 부탁하는 대신 response_format 의 JSON 스키마로 강제한다. 스키마의 필드 이름이 응답을 읽는 이름과 같아야 한다
    @Test
    void GeneratedQuiz_의_JSON_스키마를_response_format_으로_보낸다() {
        StubChatModel chatModel = new StubChatModel(prompt -> respond(QUIZ_JSON));

        adapterWith(chatModel).generateQuiz(REQUEST);

        assertThat(chatModel.received.getOptions()).isInstanceOfSatisfying(OpenAiChatOptions.class, options -> {
            assertThat(options.getResponseFormat().getType()).isEqualTo(OpenAiChatModel.ResponseFormat.Type.JSON_SCHEMA);
            assertThat(options.getResponseFormat().getJsonSchema())
                    .contains("\"questions\"", "\"conceptNo\"", "\"sourceQuote\"", "\"sourceChunkSeq\"", "\"isCorrect\"");
        });
        assertThat(chatModel.received.getUserMessage().getText()).doesNotContain("JSON Schema");
    }

    @Test
    void 호출이_실패하면_QuizGenerationException_으로_감싼다() {
        RuntimeException failure = new RuntimeException("429 Too Many Requests");
        LlmQuizGenerationAdapter adapter = adapterWith(new StubChatModel(prompt -> {
            throw failure;
        }));

        assertThatThrownBy(() -> adapter.generateQuiz(REQUEST))
                .isInstanceOf(QuizGenerationException.class)
                .hasRootCause(failure);
    }

    // luna 가 답을 쓰다 max_tokens 에 걸리면 이렇게 온다
    @Test
    void JSON_이_깨져_있으면_QuizGenerationException_이다() {
        String cutOff = QUIZ_JSON.substring(0, QUIZ_JSON.length() / 2);
        LlmQuizGenerationAdapter adapter = adapterWith(new StubChatModel(prompt -> respond(cutOff)));

        assertThatThrownBy(() -> adapter.generateQuiz(REQUEST)).isInstanceOf(QuizGenerationException.class);
    }

    // luna 가 추론에 출력 상한을 다 쓰면 이렇게 온다
    @Test
    void 응답이_비어_있으면_QuizGenerationException_이다() {
        LlmQuizGenerationAdapter adapter = adapterWith(new StubChatModel(prompt -> respond("")));

        assertThatThrownBy(() -> adapter.generateQuiz(REQUEST)).isInstanceOf(QuizGenerationException.class);
    }

    // Claude 가 max_tokens 에 걸리면 게이트웨이가 빈 객체를 정상 응답처럼 돌려준다. 파싱은 되지만 쓸 내용이 없다
    @Test
    void 빈_객체가_오면_QuizGenerationException_이다() {
        LlmQuizGenerationAdapter adapter = adapterWith(new StubChatModel(prompt -> respond("{}")));

        assertThatThrownBy(() -> adapter.generateQuiz(REQUEST)).isInstanceOf(QuizGenerationException.class);
    }

    // 근거가 없으면 내지 말라는 지시를 따른 응답이다. 잘린 응답({})과 달리 목록이 있어 실패로 보지 않는다
    @Test
    void 문제_목록이_빈_채로_끝까지_오면_문제가_없는_결과로_돌려준다() {
        GeneratedQuiz quiz = adapterWith(new StubChatModel(prompt -> respond("{\"questions\": []}")))
                .generateQuiz(REQUEST);

        assertThat(quiz.questions()).isEmpty();
    }

    // 빈 목록이어도 출력이 상한에 닿았으면 끝까지 썼는지 알 수 없어 실패로 본다
    @Test
    void 문제_목록이_비어도_출력이_상한에_닿으면_QuizGenerationException_이다() {
        LlmQuizGenerationAdapter adapter = adapterWith(
                new StubChatModel(prompt -> respond("{\"questions\": []}", MAX_TOKENS)));

        assertThatThrownBy(() -> adapter.generateQuiz(REQUEST)).isInstanceOf(QuizGenerationException.class);
    }

    // 끝난 이유는 모델마다 믿을 수 없어, 출력 토큰이 상한에 닿았으면 내용이 온전해 보여도 버린다
    @Test
    void 출력이_상한에_닿으면_내용이_있어도_QuizGenerationException_이다() {
        LlmQuizGenerationAdapter adapter = adapterWith(new StubChatModel(prompt -> respond(QUIZ_JSON, MAX_TOKENS)));

        assertThatThrownBy(() -> adapter.generateQuiz(REQUEST)).isInstanceOf(QuizGenerationException.class);
    }

    @Test
    void 출력이_상한보다_적으면_그대로_쓴다() {
        GeneratedQuiz quiz = adapterWith(new StubChatModel(prompt -> respond(QUIZ_JSON, MAX_TOKENS - 1)))
                .generateQuiz(REQUEST);

        assertThat(quiz.questions()).hasSize(1);
    }
}
