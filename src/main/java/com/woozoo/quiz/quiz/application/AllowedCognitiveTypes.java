package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

// 개념의 태그로 그 개념에서 낼 수 있는 인지 유형을 정한다.
// 태그는 자료에 무엇이 적혀 있는지라 개념과 함께 저장하고, 유형으로 옮기는 것은 퀴즈의 정책이라 쓸 때 정한다.
// 그래서 이 표를 바꾸면 이미 올린 자료에도 바로 적용된다. 유형 지시 파일(prompts/types)에 태그마다 어느 유형의 재료인지 적혀 있어 함께 바꾼다
final class AllowedCognitiveTypes {

    private AllowedCognitiveTypes() {}

    // 정의와 사실은 어느 개념에나 있어 REMEMBER 는 늘 허용한다. 태그 둘이 같은 유형으로 가거나 태그 하나가 두 유형으로 갈 수 있어 집합으로 모은다.
    // EnumSet 이라 유형 순서가 지켜져 user 메시지에 늘 같은 순서로 나가고, 부를 때마다 새로 만들어 받은 쪽이 고쳐도 된다
    static Set<CognitiveType> of(List<ConceptTag> tags) {
        Set<CognitiveType> allowed = EnumSet.of(CognitiveType.REMEMBER);

        for (ConceptTag tag : tags) {
            allowed.addAll(typesOf(tag));
        }
        return allowed;
    }

    // default 를 두지 않아, 태그가 늘면 여기서 컴파일 오류가 나 매핑을 빠뜨리지 않는다.
    // CONDITION 은 처음 보는 사례가 조건에 드는지 가르는 이해이면서, 적힌 수치 기준이나 범위에 새 값을 대어 보면 적용이다.
    // 이해에만 묶었을 때 이런 문제를 생성기가 이해로 붙이면 판정이 적용으로 보고, 적용으로 붙이면 검증기가 막아 어느 쪽으로도 남지 않았다
    private static Set<CognitiveType> typesOf(ConceptTag tag) {
        return switch (tag) {
            case CONTRAST -> EnumSet.of(CognitiveType.UNDERSTAND);
            case CONDITION -> EnumSet.of(CognitiveType.UNDERSTAND, CognitiveType.APPLY);
            case RULE -> EnumSet.of(CognitiveType.APPLY);
            case FACTORS -> EnumSet.of(CognitiveType.ANALYZE);
            case TRADEOFF -> EnumSet.of(CognitiveType.EVALUATE);
        };
    }
}
