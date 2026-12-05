package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.CognitiveType;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 사용자가 고른 개념들에 인지 유형별 문제 수를 나눠 준다.
// 개념마다 따로 나누면 동점 처리 때문에 늘 기억·이해·적용이 뽑혀, 퀴즈 전체에서 분석·평가가 빠진다.
// 그래서 퀴즈 전체의 유형 수를 먼저 정하고(CognitiveMix), 그 수를 개념에 나눠 준다
final class ConceptAllocation {

    private ConceptAllocation() {
    }

    // conceptNo 는 생성 요청 안의 개념 번호, quota 는 그 개념에 낼 문제 수, allowedTypes 는 그 개념에서 낼 수 있는 유형이다
    record ConceptQuota(int conceptNo, int quota, Set<CognitiveType> allowedTypes) {
    }

    // 결과는 받은 개념 순서를 지키고, 개념마다 몫만큼 채운다. 0 인 유형은 넣지 않는다.
    // 기억은 어느 개념에나 있는 정의와 사실이라, 다른 유형이 모자란 칸을 기억으로 채운다.
    // 그래서 고른 개념이 빠지지 않고 문제 수의 합이 늘 몫의 합과 같다.
    // perConceptTypeCap 은 한 개념이 기억이 아닌 한 유형을 몇 문제까지 받는지다. 한 개념에서 같은 유형이 몰리지 않게 한다
    static Map<Integer, Map<CognitiveType, Integer>> allocate(List<ConceptQuota> concepts,
                                                          Map<CognitiveType, Integer> weight, int perConceptTypeCap) {
        Map<CognitiveType, Integer> typeCounts = CognitiveMix.allocate(
                weight, concepts.stream().mapToInt(ConceptQuota::quota).sum(), capsOf(concepts, perConceptTypeCap));

        Map<Integer, Map<CognitiveType, Integer>> result = new LinkedHashMap<>();
        Map<Integer, Integer> assigned = new LinkedHashMap<>();
        for (ConceptQuota concept : concepts) {
            result.put(concept.conceptNo(), new EnumMap<>(CognitiveType.class));
            assigned.put(concept.conceptNo(), 0);
        }

        // 낼 수 있는 개념이 적은 유형부터 나눠, 그 유형만 받을 수 있는 개념의 칸이 다른 유형에 먼저 차지 않게 한다.
        // 개념 수가 같으면 높은 유형이 먼저다. 높은 유형일수록 재료가 드물다
        List<CognitiveType> order = typeCounts.keySet().stream()
                .filter(type -> type != CognitiveType.REMEMBER)
                .sorted(Comparator.comparingLong((CognitiveType type) -> concepts.stream()
                                .filter(concept -> concept.allowedTypes().contains(type)).count())
                        .thenComparing(Comparator.reverseOrder()))
                .toList();

        // 한 문제씩, 받을 수 있는 개념 가운데 지금 문제가 가장 적은 개념에 준다. 같으면 앞에 고른 개념이다.
        // 받을 개념이 없는 몫은 버리고 아래에서 기억으로 채운다
        for (CognitiveType type : order) {
            for (int i = 0; i < typeCounts.get(type); i++) {
                concepts.stream()
                        .filter(concept -> concept.allowedTypes().contains(type))
                        .filter(concept -> assigned.get(concept.conceptNo()) < concept.quota())
                        .filter(concept -> result.get(concept.conceptNo()).getOrDefault(type, 0) < perConceptTypeCap)
                        .min(Comparator.comparingInt(concept -> assigned.get(concept.conceptNo())))
                        .ifPresent(concept -> {
                            result.get(concept.conceptNo()).merge(type, 1, Integer::sum);
                            assigned.merge(concept.conceptNo(), 1, Integer::sum);
                        });
            }
        }

        for (ConceptQuota concept : concepts) {
            int left = concept.quota() - assigned.get(concept.conceptNo());
            if (left > 0) {
                result.get(concept.conceptNo()).merge(CognitiveType.REMEMBER, left, Integer::sum);
            }
        }
        return result;
    }

    // 유형마다 그 유형을 낼 수 있는 개념들이 받을 수 있는 수를 더한다.
    // 기억은 칸을 채우는 유형이라 개념의 몫만큼 받을 수 있게 둔다
    private static Map<CognitiveType, Integer> capsOf(List<ConceptQuota> concepts, int perConceptTypeCap) {
        Map<CognitiveType, Integer> caps = new EnumMap<>(CognitiveType.class);
        for (ConceptQuota concept : concepts) {
            caps.merge(CognitiveType.REMEMBER, concept.quota(), Integer::sum);
            for (CognitiveType type : concept.allowedTypes()) {
                if (type != CognitiveType.REMEMBER) {
                    caps.merge(type, Math.min(perConceptTypeCap, concept.quota()), Integer::sum);
                }
            }
        }
        return caps;
    }
}
