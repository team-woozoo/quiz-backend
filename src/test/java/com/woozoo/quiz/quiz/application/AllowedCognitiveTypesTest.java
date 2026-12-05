package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AllowedCognitiveTypesTest {

    // 재료 표시가 없어도 정의와 사실은 있어 기억 문제는 낼 수 있다
    @Test
    void 태그가_없으면_기억만_허용한다() {
        assertThat(AllowedCognitiveTypes.of(List.of())).containsExactly(CognitiveType.REMEMBER);
    }

    @Test
    void 태그마다_짝지은_유형을_더한다() {
        assertThat(AllowedCognitiveTypes.of(List.of(ConceptTag.RULE, ConceptTag.FACTORS)))
                .containsExactly(CognitiveType.REMEMBER, CognitiveType.APPLY, CognitiveType.ANALYZE);
    }

    // 둘 다 이해로 가서, 리스트였다면 상한을 셀 때 이해가 두 번 세어진다
    @Test
    void 같은_유형으로_가는_태그가_여럿이어도_한_번만_든다() {
        assertThat(AllowedCognitiveTypes.of(List.of(ConceptTag.CONTRAST, ConceptTag.CONDITION, ConceptTag.RULE)))
                .containsExactly(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY);
    }

    // 조건의 기준에 새 값을 대어 보는 문제는 판정이 적용으로 본다. 그래서 CONDITION 은 이해와 적용을 함께 허용한다
    @Test
    void 조건은_이해와_적용을_함께_허용한다() {
        assertThat(AllowedCognitiveTypes.of(List.of(ConceptTag.CONDITION)))
                .containsExactly(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY);
    }

    // 태그를 적은 순서와 상관없이 유형 순서로 나와, user 메시지가 늘 같다
    @Test
    void 모든_태그가_있으면_다섯_유형이_유형_순서로_나온다() {
        assertThat(AllowedCognitiveTypes.of(List.of(
                ConceptTag.TRADEOFF, ConceptTag.RULE, ConceptTag.CONTRAST, ConceptTag.FACTORS, ConceptTag.CONDITION)))
                .containsExactly(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY,
                        CognitiveType.ANALYZE, CognitiveType.EVALUATE);
    }

    // 워커가 열어 둔 유형을 결과에 더하므로, 부를 때마다 다른 집합이어야 한 개념의 변경이 다른 개념에 번지지 않는다
    @Test
    void 부를_때마다_새_집합을_준다() {
        Set<CognitiveType> first = AllowedCognitiveTypes.of(List.of(ConceptTag.RULE));
        first.remove(CognitiveType.REMEMBER);

        assertThat(AllowedCognitiveTypes.of(List.of(ConceptTag.RULE)))
                .containsExactly(CognitiveType.REMEMBER, CognitiveType.APPLY);
    }
}
