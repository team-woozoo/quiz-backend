package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.concept.domain.ConceptPage;
import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.concept.domain.MaterialConcept;
import com.woozoo.quiz.concept.domain.UserConcept;
import com.woozoo.quiz.concept.persistence.MaterialConceptRepository;
import com.woozoo.quiz.concept.persistence.UserConceptRepository;
import com.woozoo.quiz.global.error.BusinessException;
import com.woozoo.quiz.global.error.ErrorCode;
import com.woozoo.quiz.material.domain.StoredChunk;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.GenerationJob;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.domain.QuizKind;
import com.woozoo.quiz.quiz.persistence.GenerationJobRepository;
import com.woozoo.quiz.quiz.persistence.QuizRepository;
import com.woozoo.quiz.quiz.application.ConceptAllocation.ConceptQuota;
import com.woozoo.quiz.quiz.port.ConceptSelection;
import com.woozoo.quiz.quiz.port.AssignedConcept;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.woozoo.quiz.quiz.port.SourceChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// @Async 는 같은 클래스 안에서 부르면 프록시를 거치지 않아 동기로 돈다. 그래서 서비스와 다른 컴포넌트로 둔다
@Slf4j
@Component
public class QuizGenerationWorker {

    private final GenerationJobRepository generationJobRepository;
    private final MaterialRepository materialRepository;
    private final MaterialConceptRepository materialConceptRepository;
    private final UserConceptRepository userConceptRepository;
    private final QuizRepository quizRepository;
    private final ParallelQuizGenerator parallelQuizGenerator;
    private final GeneratedQuizValidator generatedQuizValidator;
    private final QuizWriter quizWriter;
    private final Map<Difficulty, Map<CognitiveType, Integer>> weightByDifficulty;
    private final int questionCount;
    private final int perConceptTypeCap;
    private final int singleConceptQuestionCount;
    private final int perConceptQuestionCount;
    private final int singleConceptTypeCap;
    private final int askedQuestionLimit;
    private final int questionsPerPage;
    private final ApplicationEventPublisher eventPublisher;
    private final QuestionTypeJudger questionTypeJudger;
    // 태그와 상관없이 모든 개념이 허용하는 유형. 개념 여럿을 엮어야 나오는 유형을 태그로 막지 않는지 시험할 때 쓴다
    private final Set<CognitiveType> openTypes;
    // OX 에서 내지 않는 유형. 문장 하나의 참거짓만 가리는 형식이라 원인을 가려내거나 대안을 저울질하는 판단이 문장에 미리 들어간다
    private final Set<CognitiveType> oxSkippedTypes;

    public QuizGenerationWorker(GenerationJobRepository generationJobRepository,
                                MaterialRepository materialRepository,
                                MaterialConceptRepository materialConceptRepository,
                                UserConceptRepository userConceptRepository,
                                QuizRepository quizRepository,
                                ParallelQuizGenerator parallelQuizGenerator,
                                GeneratedQuizValidator generatedQuizValidator,
                                QuizWriter quizWriter,
                                @Value("${quiz.generation.cognitive-weight.easy}") String easyWeight,
                                @Value("${quiz.generation.cognitive-weight.normal}") String normalWeight,
                                @Value("${quiz.generation.cognitive-weight.hard}") String hardWeight,
                                @Value("${quiz.generation.question-count}") int questionCount,
                                @Value("${quiz.generation.per-concept-type-cap}") int perConceptTypeCap,
                                @Value("${quiz.generation.concepts.single-question-count}") int singleConceptQuestionCount,
                                @Value("${quiz.generation.concepts.per-concept-question-count}") int perConceptQuestionCount,
                                @Value("${quiz.generation.concepts.single-concept-type-cap}") int singleConceptTypeCap,
                                @Value("${quiz.generation.concepts.asked-question-limit}") int askedQuestionLimit,
                                @Value("${quiz.generation.concepts.questions-per-page}") int questionsPerPage,
                                ApplicationEventPublisher eventPublisher, QuestionTypeJudger questionTypeJudger,
                                @Value("${quiz.generation.open-types:}") String openTypes,
                                @Value("${quiz.generation.ox-skipped-types:}") String oxSkippedTypes) {
        this.generationJobRepository = generationJobRepository;
        this.materialRepository = materialRepository;
        this.materialConceptRepository = materialConceptRepository;
        this.userConceptRepository = userConceptRepository;
        this.quizRepository = quizRepository;
        this.parallelQuizGenerator = parallelQuizGenerator;
        this.generatedQuizValidator = generatedQuizValidator;
        this.quizWriter = quizWriter;
        // 난이도는 유형을 거르지 않고 비율만 기울인다
        this.weightByDifficulty = Map.of(
                Difficulty.EASY, CognitiveMix.parse(easyWeight),
                Difficulty.NORMAL, CognitiveMix.parse(normalWeight),
                Difficulty.HARD, CognitiveMix.parse(hardWeight)
        );
        this.questionCount = questionCount;
        this.perConceptTypeCap = perConceptTypeCap;
        this.singleConceptQuestionCount = singleConceptQuestionCount;
        this.perConceptQuestionCount = perConceptQuestionCount;
        this.singleConceptTypeCap = singleConceptTypeCap;
        this.askedQuestionLimit = askedQuestionLimit;
        this.questionsPerPage = questionsPerPage;
        this.eventPublisher = eventPublisher;
        this.questionTypeJudger = questionTypeJudger;
        this.openTypes = typesOf(openTypes);
        this.oxSkippedTypes = typesOf(oxSkippedTypes);
    }

    // 쉼표로 나눈 유형 이름이다. 비어 있으면 열어 둔 유형이 없다
    private static Set<CognitiveType> typesOf(String names) {
        Set<CognitiveType> types = EnumSet.noneOf(CognitiveType.class);
        for (String name : names.split(",")) {
            if (!name.isBlank()) {
                types.add(CognitiveType.valueOf(name.strip()));
            }
        }
        return Collections.unmodifiableSet(types);
    }

    // 트랜잭션은 QuizWriter 의 저장에만 있다. 수십 초 걸리는 AI 호출 동안 DB 연결을 잡아 두지 않으려는 것이다
    @Async
    public void generate(long jobId) {
        if (!generationJobRepository.markProcessing(jobId)) {
            return;
        }
        eventPublisher.publishEvent(new JobStatusChanged(jobId));
        try {
            run(jobId);
            eventPublisher.publishEvent(new JobStatusChanged(jobId));
        } catch (QuizGenerationException e) {
            log.warn("퀴즈 생성 호출 실패: jobId={}", jobId, e);
            fail(jobId, ErrorCode.GENERATION_FAILED);
        } catch (BusinessException e) {
            fail(jobId, e.getErrorCode());
        } catch (RuntimeException e) {
            log.error("퀴즈 생성 중 예상하지 못한 오류: jobId={}", jobId, e);
            fail(jobId, ErrorCode.INTERNAL_ERROR);
        }
    }

    private void run(long jobId) {
        GenerationJob job = generationJobRepository.findById(jobId).orElseThrow();
        if (job.kind() == QuizKind.WEAKNESS) {
            runConcepts(job);
            return;
        }

        List<StoredChunk> chunks = materialRepository.findChunks(job.materialId());
        List<MaterialConcept> concepts = materialConceptRepository.findForGeneration(job.materialId());

        // 생성기는 개념을 요청 안의 번호로 가리키고, 저장은 개념 id 로 한다.
        // 번호를 두 곳에서 따로 매기면 어긋날 수 있어, 배정 개념과 대응 표를 이 반복 하나에서 만든다
        Map<Integer, Long> conceptIdByNo = new HashMap<>();
        List<AssignedConcept> assignedConcepts = new ArrayList<>();

        int no = 1;
        for (MaterialConcept concept : concepts) {
            List<ConceptTag> conceptTags = concept.tags();
            Set<CognitiveType> allowedTypes = AllowedCognitiveTypes.of(conceptTags);
            // 열어 둔 유형은 모든 개념이 허용한다. 그러면 상한이 개념 수만큼 잡히고, 그 유형의 몫에 모든 개념이 가며,
            // 검증기도 어느 개념에 붙은 문제든 받는다. 태그는 개념 하나 안의 재료만 보아 개념을 엮는 문제를 막을 수 있어서다
            allowedTypes.addAll(openTypes);
            assignedConcepts.add(new AssignedConcept(no, concept.name(), concept.description(),
                    concept.chunkSeqs(), conceptTags, concept.questionCount(), Collections.unmodifiableSet(allowedTypes)));
            conceptIdByNo.put(no, concept.id());
            no++;
        }

        // 업로드는 개념이 하나 이상일 때만 자료를 저장한다. 그래도 개념이 없으면 문제를 붙일 곳이 없어 생성기를 부르지 않고 끝낸다
        if (assignedConcepts.isEmpty()) {
            throw new BusinessException(ErrorCode.NO_VALID_QUESTIONS);
        }

        // 재료가 모자라면 유형별 개수의 합이 설정한 문제 수보다 작다. 생성기와 검증기가 같은 수를 보게 합을 문제 수로 넘긴다
        Map<CognitiveType, Integer> cognitiveTypeCounts = cognitiveTypeCountsOf(assignedConcepts, job.difficulty(), job.format());
        int total = cognitiveTypeCounts.values().stream().mapToInt(Integer::intValue).sum();

        QuizGenerationRequest request = QuizGenerationRequest.forNormal(
                chunks.stream().map(chunk -> new SourceChunk(chunk.seq(), chunk.content())).toList(),
                job.format(),
                job.difficulty(),
                total,
                cognitiveTypeCounts,
                assignedConcepts
        );

        GeneratedQuiz validated = generateAndValidate(request);

        // AI 는 청크를 seq 로 가리키고 DB 는 id 로 잇는다
        Map<Integer, Long> chunkIdBySeq = chunks.stream()
                .collect(Collectors.toMap(StoredChunk::seq, StoredChunk::id));
        quizWriter.save(job, validated, chunkIdBySeq, conceptIdByNo);
    }

    // 학생이 고른 개념들이 나온 페이지만 보내 그 개념들로 문제를 낸다.
    // 개념이 여러 자료에서 올 수 있어, 자료마다 따로인 seq 대신 보내는 순서대로 페이지 번호를 새로 매긴다.
    // 두 개념이 같은 페이지에 나오면 페이지는 한 번만 보내고 두 개념의 chunkSeqs 에 함께 넣는다.
    // 문제는 근거 페이지를 가진 원래 자료 개념에 붙여, 결과가 그 개념의 정답률에 들어가게 한다
    private void runConcepts(GenerationJob job) {
        List<Long> userConceptIds = generationJobRepository.findTargetUserConceptIds(job.id());
        boolean single = userConceptIds.size() == 1;

        List<SourceChunk> chunks = new ArrayList<>();
        Map<Long, Integer> seqByChunkId = new HashMap<>();
        Map<Integer, Long> chunkIdBySeq = new HashMap<>();
        List<AssignedConcept> assignedConcepts = new ArrayList<>();
        List<ConceptQuota> quotas = new ArrayList<>();
        // 개념 번호마다, 근거 페이지가 어느 자료 개념의 페이지인지. 대표 개념 하나가 여러 자료 개념을 묶을 수 있어 페이지로 찾는다
        Map<Integer, Map<Long, Long>> materialConceptIdByChunkIdByNo = new HashMap<>();
        List<Long> materialConceptIds = new ArrayList<>();

        for (long userConceptId : userConceptIds) {
            // 업로드 분석이 페이지 없는 개념을 버리고, 생성 중에는 자료 삭제도 막혀 개념마다 페이지가 있다
            List<ConceptPage> pages = userConceptRepository.findPages(userConceptId);
            int no = assignedConcepts.size() + 1;
            UserConcept concept = userConceptRepository.findById(userConceptId).orElseThrow();

            Map<Long, Long> materialConceptIdByChunkId = new HashMap<>();
            List<Integer> conceptSeqs = new ArrayList<>();
            for (ConceptPage page : pages) {
                // 한 페이지에 같은 대표 개념의 자료 개념이 둘 이어져 있으면 먼저 나온 개념에 붙인다
                if (materialConceptIdByChunkId.putIfAbsent(page.chunkId(), page.materialConceptId()) != null) {
                    continue;
                }
                int seq = seqByChunkId.computeIfAbsent(page.chunkId(), chunkId -> {
                    int next = chunks.size() + 1;
                    chunks.add(new SourceChunk(next, page.content()));
                    chunkIdBySeq.put(next, chunkId);
                    return next;
                });
                conceptSeqs.add(seq);
                materialConceptIds.add(page.materialConceptId());
            }
            materialConceptIdByChunkIdByNo.put(no, materialConceptIdByChunkId);

            // 열어 둔 유형은 일반 퀴즈처럼 모든 개념이 허용한다
            List<ConceptTag> tags = userConceptRepository.findTags(userConceptId);
            Set<CognitiveType> allowedTypes = AllowedCognitiveTypes.of(tags);
            allowedTypes.addAll(openTypes);
            Set<CognitiveType> allowed = Collections.unmodifiableSet(allowedTypes);
            assignedConcepts.add(new AssignedConcept(no, concept.name(), concept.description(),
                    conceptSeqs, tags, 0, allowed));

            // 페이지가 적으면 같은 사실을 돌려 쓰거나 이름표를 부풀려 개수를 채운다. 페이지 수에 맞춰 덜 낸다
            int questionCount = single ? singleConceptQuestionCount : perConceptQuestionCount;
            quotas.add(new ConceptQuota(no, Math.min(questionCount, conceptSeqs.size() * questionsPerPage), allowed));
        }
        // 그래도 보낼 페이지가 없으면 유형 없는 요청이 생성기에서 알 수 없는 오류로 끝나, 생성기를 부르지 않고 실패로 끝낸다
        if (chunks.isEmpty()) {
            throw new BusinessException(ErrorCode.NO_VALID_QUESTIONS);
        }

        // 개념이 하나면 5문제를 한 개념에 내야 해 한 유형에 둘까지 받게 한다. 여럿이면 개념마다 유형을 하나씩 받는다
        Map<Integer, Map<CognitiveType, Integer>> countsByConceptNo = ConceptAllocation.allocate(quotas,
                weightFor(job.format(), weightByDifficulty.get(job.difficulty())),
                single ? singleConceptTypeCap : perConceptTypeCap);
        List<String> askedQuestions = quizRepository.findRecentQuestionContents(
                job.userId(), materialConceptIds.stream().distinct().toList(), askedQuestionLimit);

        QuizGenerationRequest request = QuizGenerationRequest.forConcepts(chunks, job.format(), job.difficulty(),
                assignedConcepts, new ConceptSelection(countsByConceptNo, askedQuestions));

        GeneratedQuiz validated = generateAndValidate(request);
        quizWriter.saveConcepts(job, validated, chunkIdBySeq, materialConceptIdByChunkIdByNo);
    }

    // 생성은 유형마다 나눠 동시에 부르고, 모은 결과를 원래 요청으로 검사한다.
    // 판정은 AI 호출이라 비용이 들어서, 규칙 검증을 통과한 문제만 보낸다
    private GeneratedQuiz generateAndValidate(QuizGenerationRequest request) {
        GeneratedQuiz generated = parallelQuizGenerator.generate(request);
        GeneratedQuiz validated = generatedQuizValidator.validate(request, generated);
        GeneratedQuiz judged = questionTypeJudger.judge(request.chunks(), validated);

        if (judged.questions().isEmpty()) {
            throw new BusinessException(ErrorCode.NO_VALID_QUESTIONS);
        }
        return judged;
    }

    private void fail(long jobId, ErrorCode errorCode) {
        generationJobRepository.markFailed(jobId, errorCode);
        eventPublisher.publishEvent(new JobStatusChanged(jobId));
    }

    // 유형마다 그 유형을 허용하는 개념 수만큼 재료가 있다고 보고, 난이도 가중치로 나눈다.
    // 개념 하나가 같은 유형을 몇 문제 받치는지는 perConceptTypeCap 으로 정한다
    private Map<CognitiveType, Integer> cognitiveTypeCountsOf(List<AssignedConcept> assignedConcepts,
                                                              Difficulty difficulty, QuizFormat format) {
        Map<CognitiveType, Integer> caps = new EnumMap<>(CognitiveType.class);
        for (AssignedConcept assignedConcept : assignedConcepts) {
            for (CognitiveType type : assignedConcept.allowedTypes()) {
                caps.merge(type, perConceptTypeCap, Integer::sum);
            }
        }
        return CognitiveMix.allocate(weightFor(format, weightByDifficulty.get(difficulty)), questionCount, caps);
    }

    // OX 면 내지 않는 유형의 가중치를 0 으로 둔다. 가중치 0 인 유형은 재료가 있어도 몫을 받지 않아, 그 몫은 남은 유형이
    // 비율대로 나눠 받는다. 개념의 허용 유형은 그대로라 판정이 그 유형으로 본 문제는 그대로 저장한다
    private Map<CognitiveType, Integer> weightFor(QuizFormat format, Map<CognitiveType, Integer> weight) {
        if (format != QuizFormat.OX || oxSkippedTypes.isEmpty()) {
            return weight;
        }
        Map<CognitiveType, Integer> skipped = new EnumMap<>(weight);
        oxSkippedTypes.forEach(type -> skipped.put(type, 0));
        return skipped;
    }
}
