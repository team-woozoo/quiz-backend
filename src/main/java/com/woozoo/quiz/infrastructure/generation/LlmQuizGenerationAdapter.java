package com.woozoo.quiz.infrastructure.generation;

import com.woozoo.quiz.infrastructure.ResponseKeyOrder;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.SourceScope;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
import com.woozoo.quiz.quiz.port.QuizGenerationPort;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.openai.models.completions.CompletionUsage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// 학교 LLM 게이트웨이(OpenAI 호환 API, 뒤에서는 Bedrock 의 Claude)로 퀴즈를 만든다. llm 프로필에서만 뜬다
@Slf4j
@Component
@ConditionalOnProperty(name = "quiz.generation.generator", havingValue = "llm")
public class LlmQuizGenerationAdapter implements QuizGenerationPort {

    // Claude 는 캐시할 곳을 메시지에 직접 표시해야 하는데, OpenAI 형식에는 그 필드가 없다. 학교 게이트웨이(LiteLLM)가
    // 받는 이 필드로 몇 번째 메시지에 표시를 붙일지 알려 주면, 게이트웨이가 Claude 로 넘길 때 붙여 준다.
    // 표시한 메시지까지의 앞부분이 캐시된다. 생성 호출의 메시지는 [0] system 프롬프트, [1] 자료, [2] 개념과 조건이라
    // 1번에 붙이면 몫마다 같은 프롬프트와 자료를 함께 캐시하고, 몫마다 다른 뒷부분은 매번 새로 읽는다
    private static final Map<String, Object> CACHE_UNTIL_MATERIAL =
            Map.of("cache_control_injection_points", List.of(
                    Map.of("location", "message", "index", 1)));

    private final ChatClient chatClient;
    private final Resource groundedPrompt;
    private final Resource extendedPrompt;
    private final String reasoningEffort;
    private final int maxTokens;
    private final Duration warmupTimeout;
    // 근거 문제의 유형별 몫에 붙이는 그 유형의 출제 지시. 다섯 유형 모두 있다
    private final Map<CognitiveType, String> typeRules;

    public LlmQuizGenerationAdapter(ChatClient.Builder clientBuilder,
                                    @Value("classpath:prompts/quiz-generation-system.md")
                                    Resource groundedPrompt,
                                    @Value("classpath:prompts/quiz-extended-generation-system.md")
                                    Resource extendedPrompt,
                                    @Value("${quiz.generation.reasoning-effort:}")
                                    String reasoningEffort,
                                    @Value("${spring.ai.openai.timeout}")
                                    Duration timeout,
                                    @Value("${spring.ai.openai.chat.max-tokens}")
                                    int maxTokens,
                                    @Value("${quiz.generation.warmup-timeout}")
                                    Duration warmupTimeout,
                                    @Value("classpath:prompts/types/remember.md")
                                    Resource rememberRules,
                                    @Value("classpath:prompts/types/understand.md")
                                    Resource understandRules,
                                    @Value("classpath:prompts/types/apply.md")
                                    Resource applyRules,
                                    @Value("classpath:prompts/types/analyze.md")
                                    Resource analyzeRules,
                                    @Value("classpath:prompts/types/evaluate.md")
                                    Resource evaluateRules) {
        this.groundedPrompt = groundedPrompt;
        this.extendedPrompt = extendedPrompt;
        this.reasoningEffort = reasoningEffort.isBlank() ? null : reasoningEffort.strip();
        // 호출 옵션에는 Spring AI 기본값 60초의 타임아웃이 따로 붙어 클라이언트 설정보다 앞선다. 그래서 여기서 직접 정한다.
        // 판정 모델은 추론 수준을 받지 않을 수 있어, 공통 설정이 아니라 생성 클라이언트에만 붙인다.
        // 비어 있으면 보내지 않아 게이트웨이의 기본값을 쓴다
        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().timeout(timeout).extraBody(CACHE_UNTIL_MATERIAL);
        if (this.reasoningEffort != null) {
            options.reasoningEffort(this.reasoningEffort);
        }
        this.chatClient = clientBuilder
                .defaultOptions(options)
                .defaultAdvisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                .build();
        this.maxTokens = maxTokens;
        this.warmupTimeout = warmupTimeout;
        // 호출마다 파일을 읽지 않게 한 번 읽어 둔다
        this.typeRules = new EnumMap<>(CognitiveType.class);
        this.typeRules.put(CognitiveType.REMEMBER, contentOf(rememberRules));
        this.typeRules.put(CognitiveType.UNDERSTAND, contentOf(understandRules));
        this.typeRules.put(CognitiveType.APPLY, contentOf(applyRules));
        this.typeRules.put(CognitiveType.ANALYZE, contentOf(analyzeRules));
        this.typeRules.put(CognitiveType.EVALUATE, contentOf(evaluateRules));
    }

    @Override
    public GeneratedQuiz generateQuiz(QuizGenerationRequest request) {
        QuizGenerationUserMessage.Parts userMessage = QuizGenerationUserMessage.from(request);
        long startTime = System.nanoTime();
        ResponseEntity<ChatResponse, GeneratedQuiz> result;
        // 프롬프트는 LLM 으로 만드는 방식에 딸린 것이라 어댑터가 가진다. 애플리케이션은 문제 종류만 넘긴다
        Resource prompt = promptOf(request);
        try {
            result = chatClient.prompt()
                    .system(prompt)
                    // 순서가 캐시 경계와 맞물린다. [0] system, [1] 자료, [2] 개념과 조건
                    .messages(new UserMessage(userMessage.material()), new UserMessage(instructionsOf(request, userMessage)))
                    .call()
                    .responseEntity(new LenientOutputConverter<>(GeneratedQuiz.class));
        } catch (RuntimeException e) {
            // 타임아웃인지, 추론에 출력 상한을 다 써서 빈 응답이 온 것인지는 걸린 시간으로 가늠한다
            long failedAfterMs = Duration.ofNanos(System.nanoTime() - startTime).toMillis();
            throw new QuizGenerationException("LLM 호출이나 응답 해석에 실패했다 (%s, %dms, 추론 수준 %s)".formatted(
                    request.scope(), failedAfterMs, effortLabel()), e);
        }
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startTime).toMillis();

        GeneratedQuiz quiz = result.entity();
        Usage usage = result.response().getMetadata().getUsage();
        Long cacheTokens = cachedTokensOf(usage);
        // 생성기는 추론 없이 속성 순서대로 쓰므로, 이름표를 문제보다 먼저 정했는지 이 순서로 본다
        log.info("생성 응답의 속성 순서({}): {}", request.cognitiveTypeCounts().keySet(),
                ResponseKeyOrder.ofFirstItem(textOf(result.response()), "questions"));

        int outputTokens = usage.getCompletionTokens();
        boolean unreadable = quiz == null || quiz.questions() == null;
        boolean hitLimit = outputTokens >= maxTokens;

        // 잘린 응답은 모델마다 다르게 온다. luna 는 빈 문자열이나 끊긴 JSON 에 finish_reason=length 를 주지만,
        // Claude 는 게이트웨이가 구조화 출력을 도구 호출로 바꿔 처리해서 잘려도 {} 와 stop 이 온다.
        // 그래서 끝난 이유가 아니라 내용과 출력 토큰으로 판단한다. 출력이 상한에 닿았으면 내용이 있어도 끝까지
        // 썼는지 알 수 없어 버린다. 사용량이 오지 않으면 Spring AI 가 0 으로 채워 상한 검사는 지나간다.
        // 실패 원인을 가르려고 끝난 이유와 사용량을 로그에 남긴다
        if (unreadable || hitLimit) {
            log.warn("LLM 응답을 쓸 수 없다({}, {}): {}ms, 끝난 이유 {}, 입력 토큰 {}, " +
                            "출력 토큰 {}/{}, 추론 토큰 {}, 추론 수준 {}, 캐시 토큰 {}",
                    request.scope(), unreadable ? "내용 없음" : "출력 상한 도달", elapsedMs,
                    finishReasonOf(result.response()), usage.getPromptTokens(),
                    outputTokens, maxTokens, reasoningTokensOf(usage), effortLabel(), cacheTokens);
            throw new QuizGenerationException("LLM 응답을 쓸 수 없다");
        }

        // 문제 목록이 빈 채로 끝까지 온 응답은 잘린 것이 아니라, 낼 수 있는 문제가 없다고 답한 것이다.
        // 유형별 지시가 근거가 없으면 내지 말라고 하므로 정상 결과로 돌려준다. 잘린 응답은 목록 자체가 없다
        if (quiz.questions().isEmpty()) {
            log.info("LLM 생성 결과 없음({}): 요청 {}개에 낼 문제가 없다고 답했다, {}ms, 입력 토큰 {}, 출력 토큰 {}, 캐시 토큰 {}",
                    request.scope(), request.questionCount(), elapsedMs, usage.getPromptTokens(), outputTokens,
                    cacheTokens);
            return quiz;
        }

        log.info("LLM 생성 완료({}): {}ms, 입력 토큰 {}, 출력 토큰 {}, 추론 토큰 {}, 추론 수준 {}, 캐시 토큰 {}",
                request.scope(), elapsedMs, usage.getPromptTokens(), outputTokens,
                reasoningTokensOf(usage), effortLabel(), cacheTokens);

        return quiz;
    }

    // 생성 호출과 프롬프트, 자료 메시지가 글자 그대로 같아야 몫들이 이 캐시를 읽는다. 세 번째 메시지는 캐시 경계 뒤라
    // 짧은 한 줄이면 되고, 출력은 1토큰으로 막는다. 응답은 쓰지 않아 구조화 출력으로 바꾸지 않는다.
    // 몫들이 이 호출을 기다리므로 타임아웃을 짧게 두고, 실패해도 던지지 않는다.
    // 호출마다 준 옵션이 기본 옵션과 합쳐지는 방식에 기대지 않으려고 캐시 표시를 여기에도 넣는다
    @Override
    public void warmup(QuizGenerationRequest request) {
        Resource prompt = promptOf(request);
        QuizGenerationUserMessage.Parts userMessage = QuizGenerationUserMessage.from(request);
        long startTime = System.nanoTime();
        try {
            ResponseEntity<ChatResponse, GeneratedQuiz> response = chatClient.prompt()
                    .system(prompt)
                    .messages(new UserMessage(userMessage.material()), new UserMessage("준비만 한다. 답하지 않는다."))
                    .options(OpenAiChatOptions.builder()
                            .maxTokens(1)
                            .timeout(warmupTimeout)
                            .extraBody(CACHE_UNTIL_MATERIAL))
                    .call()
                    // 생성과 같은 응답 형식을 보내야 한다. 게이트웨이가 스키마를 도구 정의로 바꿔 시스템 프롬프트보다 앞에 두어,
                    // 스키마가 없으면 캐시할 앞부분이 맨 처음부터 달라진다. 1토큰 응답은 해석하지 못해 null 이 되고, 쓰지 않는다
                    .responseEntity(new LenientOutputConverter<>(GeneratedQuiz.class));
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startTime).toMillis();

            Usage usage = response.response().getMetadata().getUsage();
            log.info("생성 예열 완료({}): {}ms, 입력 토큰 {}, 출력 토큰 {}, 캐시 토큰 {}",
                    request.scope(), elapsedMs, usage.getPromptTokens(), usage.getCompletionTokens(), cachedTokensOf(usage));
        } catch (RuntimeException e) {
            long failedAfterMs = Duration.ofNanos(System.nanoTime() - startTime).toMillis();
            log.warn("생성 예열 실패({}): {}ms", request.scope(), failedAfterMs, e);
        }
    }

    private String effortLabel() {
        return reasoningEffort == null ? "기본값" : reasoningEffort;
    }

    private static String finishReasonOf(ChatResponse response) {
        return response.getResult() == null ? null : response.getResult().getMetadata().getFinishReason();
    }

    private static String textOf(ChatResponse response) {
        return response.getResult() == null ? null : response.getResult().getOutput().getText();
    }

    // 추론 토큰은 출력 토큰에 포함된다. 게이트웨이가 넘겨주지 않으면 null 로 찍힌다
    private static Long reasoningTokensOf(Usage usage) {
        if (usage.getNativeUsage() instanceof CompletionUsage completionUsage) {
            return completionUsage.completionTokensDetails()
                    .flatMap(CompletionUsage.CompletionTokensDetails::reasoningTokens)
                    .orElse(null);
        }
        return null;
    }

    // 캐시에서 읽은 입력 토큰. 게이트웨이가 넘겨주지 않으면 null 로 찍힌다
    private static Long cachedTokensOf(Usage usage) {
        if (usage.getNativeUsage() instanceof CompletionUsage completionUsage) {
            return completionUsage.promptTokensDetails()
                    .flatMap(CompletionUsage.PromptTokensDetails::cachedTokens)
                    .orElse(null);
        }
        return null;
    }

    // 근거 문제에서 유형 하나만 내는 몫이면, 그 유형의 지시를 개념과 조건 뒤에 구획으로 감싸 붙인다.
    // 근거 문제의 시스템 프롬프트는 유형마다의 기준을 이 지시로 넘겼다. 심화 프롬프트는 유형 기준을 스스로 갖고 있어 붙이지 않는다.
    // 몫마다 달라지는 내용이라 캐시 경계(자료) 뒤에 둔다. 조건 앞에 두었을 때는 답 바로 앞의 문제 수가 이겨
    // "모자라면 다른 유형으로 낸다"를 지키지 않아, 지시가 메시지의 맨 끝에 오게 한다
    private String instructionsOf(QuizGenerationRequest request, QuizGenerationUserMessage.Parts userMessage) {
        Map<CognitiveType, Integer> counts = request.cognitiveTypeCounts();
        Optional<String> rules = request.scope() == SourceScope.GROUNDED && counts.size() == 1
                ? Optional.ofNullable(typeRules.get(counts.keySet().iterator().next()))
                : Optional.empty();
        return rules.map(text -> userMessage.instructions() + "\n<type_rules>\n" + text.strip() + "\n</type_rules>\n")
                .orElse(userMessage.instructions());
    }

    private static String contentOf(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("프롬프트 파일을 읽지 못했다: " + resource.getDescription(), e);
        }
    }

    // 생성과 예열이 같은 파일을 써야 앞부분이 같아져 캐시가 맞는다
    private Resource promptOf(QuizGenerationRequest request) {
        return request.scope() == SourceScope.EXTENDED ? extendedPrompt : groundedPrompt;
    }
}
