package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.port.GeneratedQuestion;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
import com.woozoo.quiz.quiz.port.QuizGenerationPort;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

// 퀴즈 하나를 유형마다 따로 호출해 동시에 만들고 하나로 모은다. 한 번에 모든 유형을 내게 하면 가장 오래 걸리는 호출이
// 문제 수만큼 길어지고, 유형마다 나누면 가장 느린 몫 하나만큼 걸린다. 어떤 유형을 몇 개 낼지는 요청이 이미 정해 두었다.
// 일반 퀴즈와 고른 개념 퀴즈 모두 같은 길로 지나간다. 워커는 나뉜다는 것을 모르고, 검증과 판정은 모은 결과에 원래 요청으로 한다
@Component
@Slf4j
class ParallelQuizGenerator {
    private final QuizGenerationPort quizGenerationPort;
    // 호출은 응답을 기다리는 시간이 대부분이라 가상 스레드로 몫마다 하나씩 띄운다. 이 클래스만 쓰므로 빈으로 두지 않는다.
    // Executor 빈이 생기면 @Async 가 쓰는 applicationTaskExecutor 자동 설정이 물러날 수 있다
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    // 스레드 수는 막지 않으니, 게이트웨이에 동시에 나가는 생성 호출 수를 이 허가로 막는다. 싱글턴이라 모든 퀴즈가 함께 나눠 쓴다
    private final Semaphore permits;
    private final Duration timeout;

    ParallelQuizGenerator(QuizGenerationPort quizGenerationPort,
                          @Value("${quiz.generation.parallel.max-concurrent-calls}") int maxConcurrentCalls,
                          @Value("${quiz.generation.parallel.timeout}") Duration timeout) {
        this.quizGenerationPort = quizGenerationPort;
        this.permits = new Semaphore(maxConcurrentCalls);
        this.timeout = timeout;
    }

    // 일부 몫이 실패하거나 기한을 넘기면 그 몫의 문제만 빼고 나머지로 돌려준다.
    // 모든 몫이 실패했거나 기다리는 중에 끊기면, 한 번 호출이 실패했을 때와 같이 QuizGenerationException 을 던진다
    GeneratedQuiz generate(QuizGenerationRequest request) {
        // invokeAll 은 넘긴 순서대로 Future 를 돌려준다. 작업을 만들 때와 결과를 꺼낼 때 같은 목록을 써서 같은 번호끼리 짝짓는다
        List<CognitiveType> types = List.copyOf(request.cognitiveTypeCounts().keySet());
        List<Callable<GeneratedQuiz>> tasks = new ArrayList<>();
        for (CognitiveType type : types) {
            QuizGenerationRequest typedRequest = request.forType(type);
            tasks.add(taskOf(typedRequest));
        }
        try {
            // 몫들이 함께 읽을 프롬프트와 자료를 먼저 한 번 읽혀 캐시에 올린다. 동시에 출발하면 아무도 캐시를 읽지 못했다.
            // 나눠 쓸 몫이 없으면 하지 않는다. 예열도 게이트웨이 호출이라 허가를 받고, 실패해도 몫들은 그대로 출발한다
            if (tasks.size() > 1) {
                permits.acquire();
                try {
                    quizGenerationPort.warmup(request);
                } finally {
                    permits.release();
                }
            }
            // 모든 몫이 끝나거나 기한이 지나면 돌아온다. 기한이 지나면 끝나지 않은 몫을 interrupt 로 취소한다
            List<Future<GeneratedQuiz>> futures = executor.invokeAll(tasks, timeout.toMillis(), TimeUnit.MILLISECONDS);
            Map<CognitiveType, GeneratedQuiz> parts = new EnumMap<>(CognitiveType.class);
            // 모든 몫이 실패했을 때 던질 예외에 원인을 담으려고 모은다
            List<Throwable> causes = new ArrayList<>();
            // invokeAll 이 돌아온 뒤라 모든 Future 가 끝나 있어서 get 은 기다리지 않는다
            for (int i = 0; i < types.size(); i++) {
                CognitiveType type = types.get(i);

                try {
                    GeneratedQuiz result = futures.get(i).get();
                    parts.put(type, result);
                } catch (ExecutionException e) {
                    // Future 는 작업 안에서 난 예외를 종류와 상관없이 같은 껍데기로 싼다. 한 번 호출일 때 워커가 하던 구분을 여기서 다시 한다.
                    // 런타임 예외와 Error 는 우리 코드의 버그라, 몫 실패로 묻지 않고 그대로 던져 워커가 INTERNAL_ERROR 로 끝내게 한다
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException && !(cause instanceof QuizGenerationException)) {
                        throw (RuntimeException) cause;
                    }
                    if (cause instanceof Error error) {
                        throw error;
                    }
                    // 껍데기 대신 작업 안에서 난 원인을 남긴다. 대부분 어댑터의 QuizGenerationException 이다
                    log.warn("{} 생성 호출 실패", type, cause);
                    causes.add(cause);
                } catch (CancellationException e) {
                    // 런타임 예외라 컴파일러가 잡으라고 하지 않는다. 놓치면 기한을 넘긴 몫 하나로 다른 몫의 결과까지 잃는다.
                    // 스택 트레이스는 get 을 부른 자리라 남기지 않는다
                    log.warn("{} 생성 호출이 {} 안에 끝나지 않아 취소됐다", type, timeout);
                    causes.add(e);
                }
            }
            // 성공한 몫이 없을 때만 실패로 본다. 성공했는데 문제가 없는 몫은 검증과 판정을 거쳐 NO_VALID_QUESTIONS 로 끝난다.
            // 워커가 이 예외를 원인과 함께 로그로 남기니 여기서는 남기지 않는다
            if (parts.isEmpty()) {
                QuizGenerationException failure = new QuizGenerationException("모든 유형의 생성 호출이 실패했다", causes.getFirst());
                causes.stream().skip(1).forEach(failure::addSuppressed);
                throw failure;
            }
            // 판정 전에 몫마다 생성기가 몇 개를 냈는지 남긴다. 운영에서 몫이 얼마나 실패하는지도 이 줄로 본다
            log.info("병렬 생성: {}", summary(request.cognitiveTypeCounts(), parts));
            log.info("병렬 생성 겹침: {}", overlaps(parts));

            // EnumMap 이라 유형 순서로 이어 붙는다
            List<GeneratedQuestion> questions = parts.values().stream()
                    .flatMap(part -> part.questions().stream())
                    .toList();
            return new GeneratedQuiz(questions);
        } catch (InterruptedException e) {
            // 서버가 내려가는 중이다. 끊겼다는 표시를 되살려 위쪽이 멈춰야 한다는 것을 알게 한다
            Thread.currentThread().interrupt();
            throw new QuizGenerationException("병렬 생성을 기다리는 중에 중단됐다", e);
        }
    }

    // 허가는 받은 경우에만 돌려준다. acquire 를 try 밖에 두어, 기다리다 끊기면 받지 않은 허가를 돌려주지 않는다.
    // 받은 뒤에는 호출이 어떻게 끝나든 finally 에서 돌려준다. 빠뜨리면 허가가 새어 결국 모든 생성이 멈춘다.
    // 예외는 잡지 않고 Future 로 넘겨, 실패한 몫과 문제가 없는 몫을 구분하게 한다
    private Callable<GeneratedQuiz> taskOf(QuizGenerationRequest typedRequest) {
        return () -> {
            permits.acquire();
            try {
                return quizGenerationPort.generateQuiz(typedRequest);
            } finally {
                permits.release();
            }
        };
    }

    // 요청한 유형마다 돌려받은 문제 수를 요청한 수와 나란히 적는다. 돌아오지 않은 몫은 실패로 적는다.
    // 생성기는 근거가 모자라면 그 몫에서도 낮은 유형으로 낼 수 있어, 요청과 다른 이름표가 섞이면 괄호로 덧붙인다
    static String summary(Map<CognitiveType, Integer> requested, Map<CognitiveType, GeneratedQuiz> parts) {
        return requested.entrySet().stream()
                .map(entry -> {
                    GeneratedQuiz part = parts.get(entry.getKey());
                    String result = part == null ? "실패" : part.questions().size() + "/" + entry.getValue()
                            + otherLabels(entry.getKey(), part);
                    return entry.getKey().name() + " " + result;
                })
                .collect(Collectors.joining(", "));
    }

    private static String otherLabels(CognitiveType requested, GeneratedQuiz part) {
        Map<CognitiveType, Long> others = part.questions().stream()
                .filter(question -> question != null && question.cognitiveType() != requested)
                .collect(Collectors.groupingBy(GeneratedQuestion::cognitiveType,
                        () -> new EnumMap<>(CognitiveType.class), Collectors.counting()));
        if (others.isEmpty()) {
            return "";
        }
        return others.entrySet().stream()
                .map(other -> other.getKey().name() + " " + other.getValue())
                .collect(Collectors.joining(", ", " (", ")"));
    }

    // 앱이 내려갈 때 진행 중인 몫이 끝나기를 기다렸다가 닫는다
    // 몫끼리 같은 개념으로 낸 문제와, 그중 근거 쪽까지 같은 문제를 센다. 호출끼리 서로의 선택을 몰라 같은 사실을
    // 두 유형으로 물을 수 있다. 판정에서 떨어질 문제까지 세려고 모은 직후에 센다. 같은 몫 안의 겹침은 세지 않는다
    static String overlaps(Map<CognitiveType, GeneratedQuiz> parts) {
        Map<Integer, Set<CognitiveType>> typesByConcept = new LinkedHashMap<>();
        Map<Source, Set<CognitiveType>> typesBySource = new LinkedHashMap<>();
        parts.forEach((type, part) -> {
            for (GeneratedQuestion question : part.questions()) {
                // 검증 전이라 빈 문제가 섞여 있을 수 있다. 그 문제는 검증기가 버린다
                if (question == null) {
                    continue;
                }
                typesByConcept.computeIfAbsent(question.conceptNo(), no -> EnumSet.noneOf(CognitiveType.class))
                        .add(type);
                typesBySource.computeIfAbsent(new Source(question.conceptNo(), question.sourceChunkSeq()),
                        source -> EnumSet.noneOf(CognitiveType.class)).add(type);
            }
        });
        long sameConcept = typesByConcept.values().stream().filter(types -> types.size() > 1).count();
        String sameSource = typesBySource.entrySet().stream()
                .filter(entry -> entry.getValue().size() > 1)
                .map(entry -> " [개념 %d 쪽 %d: %s]".formatted(entry.getKey().conceptNo(), entry.getKey().chunkSeq(),
                        entry.getValue().stream().map(CognitiveType::name).collect(Collectors.joining(","))))
                .collect(Collectors.joining());
        long sameSourceCount = typesBySource.values().stream().filter(types -> types.size() > 1).count();
        return "같은 개념 %d건, 같은 개념·같은 쪽 %d건%s".formatted(sameConcept, sameSourceCount, sameSource);
    }

    private record Source(int conceptNo, int chunkSeq) {
    }

    @PreDestroy
    void close() {
        executor.close();
    }
}
