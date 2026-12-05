package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.concept.application.ConceptMappingService;
import com.woozoo.quiz.global.error.BusinessException;
import com.woozoo.quiz.global.error.ErrorCode;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import com.woozoo.quiz.quiz.domain.GenerationJob;
import com.woozoo.quiz.quiz.domain.NewGenerationJob;
import com.woozoo.quiz.quiz.domain.QuizKind;
import com.woozoo.quiz.quiz.persistence.GenerationJobRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

@Service
public class QuizGenerationService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final MaterialRepository materialRepository;
    private final ConceptMappingService conceptMappingService;
    private final GenerationJobRepository generationJobRepository;
    private final QuizGenerationWorker quizGenerationWorker;
    private final Clock clock;
    private final long dailyLimit;
    private final int maxConceptCount;

    public QuizGenerationService(MaterialRepository materialRepository,
                                 ConceptMappingService conceptMappingService,
                                 GenerationJobRepository generationJobRepository,
                                 QuizGenerationWorker quizGenerationWorker,
                                 Clock clock,
                                 @Value("${quiz.generation.daily-limit}") long dailyLimit,
                                 @Value("${quiz.generation.concepts.max-count}") int maxConceptCount) {
        this.materialRepository = materialRepository;
        this.conceptMappingService = conceptMappingService;
        this.generationJobRepository = generationJobRepository;
        this.quizGenerationWorker = quizGenerationWorker;
        this.clock = clock;
        this.dailyLimit = dailyLimit;
        this.maxConceptCount = maxConceptCount;
    }

    public long requestGeneration(GenerateQuizCommand command) {
        // 남의 자료도 없는 자료와 같은 응답을 줘서, 다른 사용자의 자료 id 가 있는지 알 수 없게 한다
        if (!materialRepository.existsByIdAndOwnerId(command.materialId(), command.userId())) {
            throw new BusinessException(ErrorCode.MATERIAL_NOT_FOUND);
        }
        return startJob(new NewGenerationJob(
                command.userId(), command.materialId(), QuizKind.NORMAL, command.format(), command.difficulty()));
    }

    // 고른 개념들을 대표 개념에 이은 뒤 일반 생성과 같은 한도와 진행 중 제한을 거쳐 작업을 하나 만든다.
    // 개념마다 따로 요청하면 진행 중 작업 제한과 하루 횟수에 바로 걸려, 여러 개념을 한 퀴즈로 만든다.
    // 잇기는 개념마다 따로 커밋된다. 그 뒤 다른 개념이나 한도에 걸려도 이은 대표 개념은 남지만, 다음 요청이 그대로 다시 쓴다
    public long requestConceptsGeneration(GenerateConceptsQuizCommand command) {
        List<Long> materialConceptIds = command.materialConceptIds();
        // 같은 개념이 두 번 오면 그 개념에 문제가 몰리고, 작업 대상의 기본 키에도 걸린다
        if (materialConceptIds.isEmpty() || materialConceptIds.size() > maxConceptCount
                || materialConceptIds.stream().distinct().count() != materialConceptIds.size()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        // 대표 개념 하나가 여러 자료 개념을 묶을 수 있어, 서로 다른 자료 개념이 같은 대표 개념으로 이어질 수 있다
        List<Long> userConceptIds = materialConceptIds.stream()
                .map(materialConceptId -> conceptMappingService.mapToUserConcept(materialConceptId, command.userId()))
                .distinct()
                .toList();
        return startJob(new NewGenerationJob(
                command.userId(), null, QuizKind.WEAKNESS, command.format(), command.difficulty(), userConceptIds));
    }

    // 세고 넣는 사이에 트랜잭션을 두지 않는다.
    // 같은 사용자의 동시 요청은 진행 중 작업 인덱스(V2)가 하나만 통과시켜서, 한도를 넘지 않는다.
    // 트랜잭션 안에서 작업을 넘기면 커밋 전에 백그라운드가 먼저 돌아 작업 행을 못 찾을 수 있다
    private long startJob(NewGenerationJob newGenerationJob) {
        if (!hasRemainingDailyQuota(newGenerationJob.userId())) {
            throw new BusinessException(ErrorCode.DAILY_GENERATION_LIMIT_EXCEEDED);
        }
        long jobId;
        try {
            jobId = generationJobRepository.create(newGenerationJob);
        } catch (DuplicateKeyException e) {
            // generation_job 의 유니크 제약은 진행 중 작업 인덱스(V2) 하나뿐이라, 중복이면 진행 중인 작업이 있다는 뜻이다.
            // 작업 대상의 기본 키는 대표 개념을 중복 없이 넘겨 걸리지 않는다
            throw new BusinessException(ErrorCode.GENERATION_IN_PROGRESS, e);
        }
        quizGenerationWorker.generate(jobId);
        return jobId;
    }

    public GenerationJob getJob(long userId, long jobId) {
        return generationJobRepository.findById(jobId)
                .filter(job -> job.userId() == userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.JOB_NOT_FOUND));
    }

    // 주인을 확인하지 않는다. 이미 주인 확인을 거친 연결로 보낼 때만 쓰고, 요청을 받는 곳에서는 getJob 을 쓴다
    public Optional<GenerationJob> findJob(long jobId) {
        return generationJobRepository.findById(jobId);
    }

    private boolean hasRemainingDailyQuota(long userId) {
        Instant startOfDay = LocalDate.now(clock.withZone(SEOUL)).atStartOfDay(SEOUL).toInstant();

        return generationJobRepository.countByUserIdSince(userId, startOfDay) < dailyLimit;
    }
}
