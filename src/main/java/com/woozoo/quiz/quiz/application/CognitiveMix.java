package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.global.error.BusinessException;
import com.woozoo.quiz.quiz.domain.CognitiveType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

// 퀴즈 하나에 넣을 인지 유형별 문제 수를 정한다.
// 약점 분석이 다섯 유형별로 이뤄져, 모델에 맡기면 쉬운 유형으로 몰려 빈 축이 생긴다. 그래서 개수를 정해 넘긴다.
// 난이도는 가중치로 유형의 비율을 기울이고, 자료는 유형마다 낼 수 있는 상한을 정한다. 재료가 없는 유형을 강제하면
// 생성기가 낮은 문제에 높은 이름표를 붙여서, 상한을 넘는 몫은 재료가 있는 다른 유형으로 넘긴다
final class CognitiveMix {

    private CognitiveMix() {
    }

    // 합이 문제 수와 다르면 모델이 어느 쪽을 따를지 알 수 없다. 설정 실수는 앱이 뜰 때 바로 드러나게 예외로 막는다
    static Map<CognitiveType, Integer> parse(String spec) {
        Map<CognitiveType, Integer> weights = new EnumMap<>(CognitiveType.class);
        for (String entry : spec.split(",")) {
            String[] pair = entry.strip().split(":");
            if (pair.length != 2) {
                throw new IllegalArgumentException("유형별 가중치는 TYPE:가중치 모양이어야 한다: " + entry);
            }
            CognitiveType type = CognitiveType.valueOf(pair[0].strip());
            int count = Integer.parseInt(pair[1].strip());
            if (count < 0) {
                throw new IllegalArgumentException("유형별 가중치는 0 이상이어야 한다: " + entry);
            }
            if (weights.put(type, count) != null) {
                throw new IllegalArgumentException("같은 유형이 두 번 있다: " + type);
            }
        }
        for (CognitiveType type : CognitiveType.values()) {
            if (!weights.containsKey(type)) {
                throw new IllegalArgumentException("유형별 가중치에 빠진 유형이 있다: " + type);
            }
        }
        int weightSum = weights.values().stream().mapToInt(Integer::intValue).sum();
        if (weightSum == 0) {
            throw new IllegalArgumentException("유형별 가중치의 값이 모두 0이다");
        }
        return Collections.unmodifiableMap(weights);
    }

    // 문제 수를 가중치 비율로 유형에 나누되, 유형마다 caps 를 넘지 않게 한다. 결과에 0 인 유형은 넣지 않는다.
    // caps 를 모두 써도 모자라면(개념이 적은 자료) 합이 questionCount 보다 작다.
    // 가중치 0 은 그 난이도에서 내지 않는 유형이라, 재료가 있어도 다른 유형이 넘쳐도 받지 않는다
    static Map<CognitiveType, Integer> allocate(Map<CognitiveType, Integer> weight, int questionCount,
                                                Map<CognitiveType, Integer> caps) {
        // room 은 유형마다 앞으로 더 받을 수 있는 수다. 받을 수 없는 유형은 처음부터 넣지 않는다
        Map<CognitiveType, Integer> room = new EnumMap<>(CognitiveType.class);
        for (CognitiveType type : CognitiveType.values()) {
            if (caps.getOrDefault(type, 0) > 0 && weight.getOrDefault(type, 0) > 0) {
                room.put(type, caps.get(type));
            }
        }

        return fill(questionCount, room, weight);
    }

    // n 을 types 에 가중치 비율로 나눈다. 상한은 모르고, 합은 정확히 n 이다(최대 나머지 방식).
    // 정수 몫을 먼저 주고, 버려진 소수 부분이 큰 유형부터 하나씩 더 준다. 정수 나머지로 비교해 소수 오차 없이 동점을 가린다
    private static Map<CognitiveType, Integer> split(int n, Collection<CognitiveType> types,
                                                     Map<CognitiveType, Integer> weight) {
        Map<CognitiveType, Integer> share = new EnumMap<>(CognitiveType.class);
        Map<CognitiveType, Integer> remainder = new EnumMap<>(CognitiveType.class);
        int weightSum = types.stream().mapToInt(type -> weight.getOrDefault(type, 0)).sum();
        for (CognitiveType type : types) {
            int product = n * weight.getOrDefault(type, 0);
            share.put(type, product / weightSum);
            remainder.put(type, product % weightSum);
        }

        // 소수 부분이 같으면 가중치가 큰 유형, 그것도 같으면 높은 유형이 먼저다. 같은 입력이면 늘 같은 결과가 나온다
        List<CognitiveType> order = new ArrayList<>(types);
        order.sort(Comparator.comparingInt((CognitiveType type) -> remainder.get(type)).reversed()
                .thenComparing(weight::get, Comparator.reverseOrder())
                .thenComparing(Comparator.reverseOrder()));

        int left = n - share.keySet().stream().mapToInt(share::get).sum();
        for (CognitiveType type : order) {
            if (left == 0) {
                break;
            }
            share.merge(type, 1, Integer::sum);
            left--;
        }
        return share;
    }

    // n 을 room 의 유형에 나눠 주고, room 을 넘친 몫은 아직 여유가 있는 유형으로 다시 나눈다.
    // 회차마다 상한에 닿은 유형이 room 에서 빠지거나 넘친 몫이 0 이 되어, 유형 수만큼 안에 끝난다.
    // room 은 이 호출 안에서 줄여 가며 다음 회차에 넘긴다
    private static Map<CognitiveType, Integer> fill(int n, Map<CognitiveType, Integer> room,
                                                    Map<CognitiveType, Integer> weight) {
        Map<CognitiveType, Integer> result = new EnumMap<>(CognitiveType.class);
        if (n == 0 || room.isEmpty()) {
            return result;
        }
        Map<CognitiveType, Integer> required = split(n, room.keySet(), weight);

        int overflow = 0;
        for (CognitiveType type : CognitiveType.values()) {
            int need = required.getOrDefault(type, 0);
            int space = room.getOrDefault(type, 0);
            int give = Math.min(need, space);

            if (give > 0) {
                result.put(type, give);
            }
            overflow += need - give;

            if (space - give > 0) {
                room.put(type, space - give);
            } else {
                room.remove(type);
            }
        }
        // 다음 회차들이 준 몫을 이번 회차 몫에 더한다. 같은 유형이 여러 회차에 걸쳐 받을 수 있다
        fill(overflow, room, weight).forEach((type, count) -> result.merge(type, count, Integer::sum));
        return result;
    }
}
