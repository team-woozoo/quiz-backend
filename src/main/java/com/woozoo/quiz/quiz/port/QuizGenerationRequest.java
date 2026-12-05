package com.woozoo.quiz.quiz.port;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;

import java.util.List;
import java.util.Map;
import java.util.Set;

// cognitiveTypeCounts 는 유형별로 만들 문제 수다. 합은 questionCount 와 같다.
// assignedConcepts 는 생성기가 문제를 붙일 개념이다. 생성기는 개념을 만들지 않고 no 로 가리킨다.
// focus 는 약점 퀴즈처럼 개념 하나로만 낼 때 있고, 자료 전체로 낼 때는 null 이다. 약점 퀴즈도 그 개념을 1번 배정 개념으로 함께 담는다.
// selection 은 학생이 고른 개념들로 낼 때 있고, 개념마다 낼 문제 수를 담는다. 다른 경우는 null 이다.
// 경우마다 규칙이 달라 생성자 대신 forNormal, forWeakness, forConcepts 로 만든다
public record QuizGenerationRequest (
        List<SourceChunk> chunks, QuizFormat format,
        Difficulty difficulty, int questionCount,
        Map<CognitiveType, Integer> cognitiveTypeCounts,
        List<AssignedConcept> assignedConcepts,
        ConceptFocus focus,
        ConceptSelection selection) {

    // 자료 전체로 내는 일반 퀴즈다. 개념은 워커가 저장된 개념에 번호를 매겨 넘긴다
    public static QuizGenerationRequest forNormal(List<SourceChunk> chunks, QuizFormat format,
                                                  Difficulty difficulty, int questionCount,
                                                  Map<CognitiveType, Integer> cognitiveTypeCounts,
                                                  List<AssignedConcept> assignedConcepts) {
        return new QuizGenerationRequest(chunks, format, difficulty,
                questionCount, cognitiveTypeCounts,
                assignedConcepts, null, null);
    }

    // 약점 퀴즈다. 겨냥한 개념 하나를 1번 배정 개념으로 만들어 담는다
    public static QuizGenerationRequest forWeakness(List<SourceChunk> chunks, QuizFormat format,
                                                    Difficulty difficulty, int questionCount,
                                                    Map<CognitiveType, Integer> cognitiveTypeCounts,
                                                    ConceptFocus focus, List<ConceptTag> tags, Set<CognitiveType> allowedTypes) {
        // 약점 퀴즈는 겨냥한 개념 하나로만 낸다. 그 개념을 1번으로 두고, 보낸 페이지를 모두 그 개념의 범위로 본다
        AssignedConcept focusConcept = new AssignedConcept(1, focus.name(), focus.description(),
                chunks.stream().map(SourceChunk::seq).toList(), tags, 0, allowedTypes);
        return new QuizGenerationRequest(chunks, format,
                difficulty, questionCount,
                cognitiveTypeCounts, List.of(focusConcept),
                focus, null);
    }

    // 학생이 고른 개념들로 낸다. 개념이 여러 자료에서 올 수 있어, 워커가 보내는 페이지에 번호를 새로 매기고
    // 개념의 chunkSeqs 도 그 번호로 넘긴다. 유형별 문제 수와 문제 수는 개념마다 배분한 수를 더해 정한다
    public static QuizGenerationRequest forConcepts(List<SourceChunk> chunks, QuizFormat format, Difficulty difficulty,
                                                    List<AssignedConcept> concepts, ConceptSelection selection) {
        Map<CognitiveType, Integer> typeCounts = selection.typeCounts();
        int questionCount = typeCounts.values().stream().mapToInt(Integer::intValue).sum();
        return new QuizGenerationRequest(chunks, format, difficulty, questionCount,
                typeCounts, concepts, null, selection);
    }

    // 유형별로 호출을 나눌 때 그 유형 하나만 내는 요청으로 좁힌다. 일반과 약점 퀴즈 모두 같은 규칙이라, 종류를 가르는
    // focus 는 그대로 넘긴다. 문제 수는 배분이 이미 정한 그 유형의 개수다.
    // 나눠 보내는 쪽은 맵의 키로만 부르므로, 맵에 없는 유형은 잘못 부른 것으로 보고 막는다
    public QuizGenerationRequest forType(CognitiveType type) {
        Integer count = cognitiveTypeCounts.get(type);
        if (count == null) {
            throw new IllegalArgumentException("요청에 없는 유형: " + type);
        }
        // 고른 개념들로 낼 때는 그 유형을 배분받은 개념만 남긴다. 허용 유형으로 거르면 몫이 없는 개념에도 낼 수 있다
        if (selection != null) {
            List<AssignedConcept> concepts = assignedConcepts.stream()
                    .filter(assignedConcept -> selection.has(assignedConcept.no(), type))
                    .toList();
            return new QuizGenerationRequest(chunks, format, difficulty, count,
                    Map.of(type, count), concepts, focus, selection.forType(type));
        }
        // 그 유형을 허용하는 개념만 남긴다. 상한을 그 유형을 허용하는 개념 수로 세어 나누므로 개수가 있으면 개념도 하나 이상 남는다.
        // 번호는 다시 매기지 않는다. 저장과 검증이 원래 요청의 번호로 개념을 찾는다
        List<AssignedConcept> concepts = assignedConcepts.stream()
                .filter(assignedConcept -> assignedConcept.allowedTypes().contains(type))
                .toList();
        return new QuizGenerationRequest(chunks, format, difficulty, count,
                Map.of(type, count), concepts, focus, null);
    }
}
