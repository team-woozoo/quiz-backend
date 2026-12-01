package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.domain.SourceScope;
import com.woozoo.quiz.quiz.port.AssignedConcept;
import com.woozoo.quiz.quiz.port.GeneratedQuestion;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
import com.woozoo.quiz.quiz.port.QuizGenerationPort;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.woozoo.quiz.quiz.port.SourceChunk;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParallelQuizGeneratorTest {

    private ParallelQuizGenerator generator;

    @AfterEach
    void close() {
        if (generator != null) {
            generator.close();
        }
    }

    private ParallelQuizGenerator generatorOf(QuizGenerationPort port, int maxConcurrentCalls, Duration timeout) {
        generator = new ParallelQuizGenerator(port, maxConcurrentCalls, timeout);
        return generator;
    }

    // 개념 하나가 세 유형을 모두 허용해서 어느 유형으로 좁혀도 개념이 남는다
    private static QuizGenerationRequest request() {
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 2);
        counts.put(CognitiveType.UNDERSTAND, 1);
        counts.put(CognitiveType.APPLY, 3);
        AssignedConcept concept = new AssignedConcept(1, "TCP", "연결 지향 전송이다.", List.of(1), List.of(), 0,
                EnumSet.of(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY));
        return QuizGenerationRequest.forNormal(List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다.")),
                QuizFormat.MULTIPLE_CHOICE, Difficulty.NORMAL, 6, counts, List.of(concept), SourceScope.GROUNDED);
    }

    // 받은 요청의 유형으로 요청한 수만큼 문제를 만든다
    private static GeneratedQuiz answer(QuizGenerationRequest typed) {
        CognitiveType type = typed.cognitiveTypeCounts().keySet().iterator().next();
        List<GeneratedQuestion> questions = new ArrayList<>();
        for (int i = 0; i < typed.questionCount(); i++) {
            questions.add(new GeneratedQuestion(1, type + " 문제 " + i, "TCP는 연결 지향 프로토콜이다.",
                    type, "해설", List.of(), 1));
        }
        return new GeneratedQuiz(questions);
    }

    private static CognitiveType typeOf(QuizGenerationRequest typed) {
        return typed.cognitiveTypeCounts().keySet().iterator().next();
    }

    @Test
    void 유형마다_그_유형만_담은_요청으로_한_번씩_부른다() {
        Queue<QuizGenerationRequest> received = new ConcurrentLinkedQueue<>();
        generatorOf(typed -> {
            received.add(typed);
            return answer(typed);
        }, 5, Duration.ofSeconds(5)).generate(request());

        assertThat(received).hasSize(3);
        assertThat(received).extracting(QuizGenerationRequest::cognitiveTypeCounts)
                .containsExactlyInAnyOrder(Map.of(CognitiveType.REMEMBER, 2), Map.of(CognitiveType.UNDERSTAND, 1),
                        Map.of(CognitiveType.APPLY, 3));
        assertThat(received).extracting(QuizGenerationRequest::questionCount).containsExactlyInAnyOrder(2, 1, 3);
    }

    @Test
    void 몫의_문제를_유형_순서로_이어_붙인다() {
        GeneratedQuiz quiz = generatorOf(ParallelQuizGeneratorTest::answer, 5, Duration.ofSeconds(5))
                .generate(request());

        assertThat(quiz.questions()).extracting(GeneratedQuestion::cognitiveType).containsExactly(
                CognitiveType.REMEMBER, CognitiveType.REMEMBER,
                CognitiveType.UNDERSTAND,
                CognitiveType.APPLY, CognitiveType.APPLY, CognitiveType.APPLY);
    }

    @Test
    void 몫을_동시에_부른다() {
        // 세 몫이 모두 들어와야 풀리는 문이다. 하나씩 차례로 부르면 첫 몫이 문 앞에서 기다리다 실패한다
        CountDownLatch allArrived = new CountDownLatch(3);
        GeneratedQuiz quiz = generatorOf(typed -> {
            allArrived.countDown();
            try {
                if (!allArrived.await(2, TimeUnit.SECONDS)) {
                    throw new QuizGenerationException("다른 몫이 동시에 오지 않았다");
                }
            } catch (InterruptedException e) {
                throw new QuizGenerationException("중단됐다", e);
            }
            return answer(typed);
        }, 5, Duration.ofSeconds(5)).generate(request());

        assertThat(quiz.questions()).hasSize(6);
    }

    @Test
    void 동시에_나가는_호출은_허가_수를_넘지_않는다() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        generatorOf(typed -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new QuizGenerationException("중단됐다", e);
            } finally {
                inFlight.decrementAndGet();
            }
            return answer(typed);
        }, 1, Duration.ofSeconds(5)).generate(request());

        assertThat(maxInFlight.get()).isEqualTo(1);
    }

    @Test
    void 한_몫이_실패하면_그_몫만_빼고_돌려준다() {
        GeneratedQuiz quiz = generatorOf(typed -> {
            if (typeOf(typed) == CognitiveType.UNDERSTAND) {
                throw new QuizGenerationException("LLM 호출이나 응답 해석에 실패했다");
            }
            return answer(typed);
        }, 5, Duration.ofSeconds(5)).generate(request());

        assertThat(quiz.questions()).extracting(GeneratedQuestion::cognitiveType)
                .containsOnly(CognitiveType.REMEMBER, CognitiveType.APPLY)
                .hasSize(5);
    }

    @Test
    void 기한을_넘긴_몫은_취소하고_나머지를_돌려준다() {
        AtomicBoolean interrupted = new AtomicBoolean();
        long started = System.nanoTime();
        GeneratedQuiz quiz = generatorOf(typed -> {
            if (typeOf(typed) == CognitiveType.APPLY) {
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException e) {
                    interrupted.set(true);
                    throw new QuizGenerationException("중단됐다", e);
                }
            }
            return answer(typed);
        }, 5, Duration.ofMillis(300)).generate(request());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(quiz.questions()).extracting(GeneratedQuestion::cognitiveType)
                .containsOnly(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND)
                .hasSize(3);
        assertThat(elapsedMillis).isLessThan(5_000);
        assertThat(interrupted).isTrue();
    }

    @Test
    void 모든_몫이_실패하면_첫_원인을_담고_나머지는_덧붙여_던진다() {
        assertThatThrownBy(() -> generatorOf(typed -> {
            throw new QuizGenerationException(typeOf(typed) + " 실패");
        }, 5, Duration.ofSeconds(5)).generate(request()))
                .isInstanceOf(QuizGenerationException.class)
                .hasMessage("모든 유형의 생성 호출이 실패했다")
                .satisfies(e -> {
                    assertThat(e.getCause()).hasMessage("REMEMBER 실패");
                    assertThat(e.getSuppressed()).extracting(Throwable::getMessage)
                            .containsExactly("UNDERSTAND 실패", "APPLY 실패");
                });
    }

    @Test
    void 호출_실패가_아닌_예외는_몫_실패로_묻지_않고_그대로_던진다() {
        IllegalStateException bug = new IllegalStateException("버그");

        assertThatThrownBy(() -> generatorOf(typed -> {
            if (typeOf(typed) == CognitiveType.UNDERSTAND) {
                throw bug;
            }
            return answer(typed);
        }, 5, Duration.ofSeconds(5)).generate(request()))
                .isSameAs(bug);
    }

    @Test
    void 몫이_실패해도_허가를_돌려줘_다음_퀴즈를_만들_수_있다() {
        AtomicBoolean failing = new AtomicBoolean(true);
        ParallelQuizGenerator generator = generatorOf(typed -> {
            if (failing.get()) {
                throw new QuizGenerationException("실패");
            }
            return answer(typed);
        }, 1, Duration.ofSeconds(2));

        assertThatThrownBy(() -> generator.generate(request())).isInstanceOf(QuizGenerationException.class);
        failing.set(false);

        // 허가가 새었다면 모든 몫이 acquire 에서 기다리다 기한을 넘겨 실패한다
        assertThat(generator.generate(request()).questions()).hasSize(6);
    }

    // 예열과 몫 호출을 일어난 순서대로 적는 가짜 생성기
    static class RecordingPort implements QuizGenerationPort {
        final Queue<String> calls = new ConcurrentLinkedQueue<>();

        @Override
        public GeneratedQuiz generateQuiz(QuizGenerationRequest typed) {
            calls.add(typeOf(typed).name());
            return answer(typed);
        }

        @Override
        public void warmup(QuizGenerationRequest request) {
            calls.add("warmup");
        }
    }

    // 몫들이 동시에 출발하면 아무도 캐시를 읽지 못해, 예열은 몫보다 먼저 끝나야 한다
    @Test
    void 몫이_여럿이면_몫을_보내기_전에_한_번_예열한다() {
        RecordingPort port = new RecordingPort();

        generatorOf(port, 5, Duration.ofSeconds(5)).generate(request());

        assertThat(port.calls).hasSize(4);
        assertThat(port.calls.peek()).isEqualTo("warmup");
        assertThat(port.calls).filteredOn("warmup"::equals).hasSize(1);
    }

    @Test
    void 몫이_하나면_나눠_쓸_상대가_없어_예열하지_않는다() {
        RecordingPort port = new RecordingPort();
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 2);
        AssignedConcept concept = new AssignedConcept(1, "TCP", "연결 지향 전송이다.", List.of(1), List.of(), 0,
                EnumSet.of(CognitiveType.REMEMBER));
        QuizGenerationRequest single = QuizGenerationRequest.forNormal(List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다.")),
                QuizFormat.MULTIPLE_CHOICE, Difficulty.NORMAL, 2, counts, List.of(concept), SourceScope.GROUNDED);

        generatorOf(port, 5, Duration.ofSeconds(5)).generate(single);

        assertThat(port.calls).containsExactly("REMEMBER");
    }

    // 예열도 허가를 받고 돌려준다. 허가가 하나뿐이어도 예열 뒤에 몫들이 차례로 나간다
    @Test
    void 허가가_하나여도_예열_뒤에_몫들이_나간다() {
        RecordingPort port = new RecordingPort();

        GeneratedQuiz quiz = generatorOf(port, 1, Duration.ofSeconds(5)).generate(request());

        assertThat(quiz.questions()).hasSize(6);
        assertThat(port.calls.peek()).isEqualTo("warmup");
    }

    private static GeneratedQuestion question(int conceptNo, int chunkSeq, CognitiveType type) {
        return new GeneratedQuestion(conceptNo, "문제", "인용", type, "해설", List.of(), chunkSeq);
    }

    // 개념 1 은 기억과 이해가 같은 쪽으로, 개념 2 는 기억과 적용이 다른 쪽으로 냈다. 개념 3 은 한 몫만 썼다
    @Test
    void 몫끼리_같은_개념과_같은_개념의_같은_쪽을_따로_센다() {
        Map<CognitiveType, GeneratedQuiz> parts = new EnumMap<>(CognitiveType.class);
        parts.put(CognitiveType.REMEMBER, new GeneratedQuiz(List.of(
                question(1, 4, CognitiveType.REMEMBER), question(2, 5, CognitiveType.REMEMBER))));
        parts.put(CognitiveType.UNDERSTAND, new GeneratedQuiz(List.of(question(1, 4, CognitiveType.UNDERSTAND))));
        parts.put(CognitiveType.APPLY, new GeneratedQuiz(List.of(
                question(2, 6, CognitiveType.APPLY), question(3, 7, CognitiveType.APPLY))));

        assertThat(ParallelQuizGenerator.overlaps(parts))
                .isEqualTo("같은 개념 2건, 같은 개념·같은 쪽 1건 [개념 1 쪽 4: REMEMBER,UNDERSTAND]");
    }

    // 몫이 요청과 다른 유형으로 낸 문제는 괄호로 보이고, 돌아오지 않은 몫은 실패로 적는다
    @Test
    void 요약은_몫마다_요청한_수와_다른_이름표와_실패를_적는다() {
        Map<CognitiveType, Integer> requested = new EnumMap<>(CognitiveType.class);
        requested.put(CognitiveType.REMEMBER, 2);
        requested.put(CognitiveType.UNDERSTAND, 1);
        requested.put(CognitiveType.EVALUATE, 2);
        Map<CognitiveType, GeneratedQuiz> parts = new EnumMap<>(CognitiveType.class);
        parts.put(CognitiveType.REMEMBER, new GeneratedQuiz(List.of(
                question(1, 4, CognitiveType.REMEMBER), question(2, 5, CognitiveType.REMEMBER))));
        parts.put(CognitiveType.EVALUATE, new GeneratedQuiz(List.of(question(3, 6, CognitiveType.UNDERSTAND))));

        assertThat(ParallelQuizGenerator.summary(requested, parts))
                .isEqualTo("REMEMBER 2/2, UNDERSTAND 실패, EVALUATE 1/2 (UNDERSTAND 1)");
    }

    // 같은 몫 안에서 한 개념을 두 번 쓴 것은 호출끼리의 겹침이 아니다
    @Test
    void 같은_몫_안에서_같은_개념을_쓴_것은_세지_않는다() {
        Map<CognitiveType, GeneratedQuiz> parts = new EnumMap<>(CognitiveType.class);
        parts.put(CognitiveType.APPLY, new GeneratedQuiz(List.of(
                question(1, 4, CognitiveType.APPLY), question(1, 4, CognitiveType.APPLY))));

        assertThat(ParallelQuizGenerator.overlaps(parts)).isEqualTo("같은 개념 0건, 같은 개념·같은 쪽 0건");
    }

    @Test
    void 몫이_성공했는데_문제가_없으면_실패가_아니라_빈_결과다() {
        GeneratedQuiz quiz = generatorOf(typed -> new GeneratedQuiz(List.of()), 5, Duration.ofSeconds(5))
                .generate(request());

        assertThat(quiz.questions()).isEmpty();
    }
}
