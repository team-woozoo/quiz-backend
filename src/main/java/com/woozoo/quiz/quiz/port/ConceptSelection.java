package com.woozoo.quiz.quiz.port;

import com.woozoo.quiz.quiz.domain.CognitiveType;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 학생이 고른 개념들로 낼 때 쓴다. 개념 번호마다 유형별로 낼 문제 수와, 그 개념들로 이미 낸 문제 문장을 담는다.
// 몇 문제를 어느 개념에 낼지는 배분(ConceptAllocation)이 정해 생성기에 넘긴다. 생성기에 고르게 나누라고만 하면
// 근거가 많은 개념으로 몰려, 고른 개념이 빠질 수 있다
public record ConceptSelection(Map<Integer, Map<CognitiveType, Integer>> countsByConceptNo,
                               List<String> askedQuestions) {

    public ConceptSelection {
        countsByConceptNo = Collections.unmodifiableMap(new LinkedHashMap<>(countsByConceptNo));
        askedQuestions = List.copyOf(askedQuestions);
    }

    // 그 개념으로 낼 문제 수다. 유형 하나로 좁힌 뒤에는 그 유형의 수다
    public int countOf(int conceptNo) {
        return countsByConceptNo.getOrDefault(conceptNo, Map.of()).values().stream()
                .mapToInt(Integer::intValue).sum();
    }

    // 퀴즈 전체의 유형별 문제 수다. 개념마다 받은 수를 유형별로 더한다
    Map<CognitiveType, Integer> typeCounts() {
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        countsByConceptNo.values().forEach(byType -> byType.forEach((type, count) -> counts.merge(type, count, Integer::sum)));
        return counts;
    }

    boolean has(int conceptNo, CognitiveType type) {
        return countsByConceptNo.getOrDefault(conceptNo, Map.of()).getOrDefault(type, 0) > 0;
    }

    // 유형 하나로 좁힌다. 그 유형을 받은 개념만 남긴다. 이미 낸 문제는 몫마다 그대로 보낸다
    ConceptSelection forType(CognitiveType type) {
        Map<Integer, Map<CognitiveType, Integer>> narrowed = new LinkedHashMap<>();
        countsByConceptNo.forEach((no, byType) -> {
            if (byType.getOrDefault(type, 0) > 0) {
                narrowed.put(no, Map.of(type, byType.get(type)));
            }
        });
        return new ConceptSelection(narrowed, askedQuestions);
    }
}
