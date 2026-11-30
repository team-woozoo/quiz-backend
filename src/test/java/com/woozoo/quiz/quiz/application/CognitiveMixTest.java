package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

class CognitiveMixTest {

    @Test
    void 가중치를_유형_순서대로_읽는다() {
        Map<CognitiveType, Integer> weight =
                CognitiveMix.parse("APPLY:3, REMEMBER:1,UNDERSTAND:1,EVALUATE:2,ANALYZE:3");

        // 설정에 적은 순서와 상관없이 user 메시지에는 REMEMBER 부터 차례로 나간다
        assertThat(weight).containsExactly(
                entry(CognitiveType.REMEMBER, 1),
                entry(CognitiveType.UNDERSTAND, 1),
                entry(CognitiveType.APPLY, 3),
                entry(CognitiveType.ANALYZE, 3),
                entry(CognitiveType.EVALUATE, 2));
    }

    // 0 은 그 난이도에서 내지 않는 유형이다
    @Test
    void 가중치_0_은_허용한다() {
        assertThat(CognitiveMix.parse("REMEMBER:3,UNDERSTAND:3,APPLY:2,ANALYZE:0,EVALUATE:0"))
                .containsEntry(CognitiveType.ANALYZE, 0)
                .containsEntry(CognitiveType.EVALUATE, 0);
    }

    // 유형을 빠뜨리면 그 유형이 말없이 사라지므로 앱이 뜰 때 막는다
    @Test
    void 빠진_유형이_있으면_예외다() {
        assertThatThrownBy(() -> CognitiveMix.parse("REMEMBER:1,UNDERSTAND:1,APPLY:1,ANALYZE:1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("EVALUATE");
    }

    // 모두 0 이면 어떤 자료로도 문제가 나오지 않는다
    @Test
    void 가중치가_모두_0_이면_예외다() {
        assertThatThrownBy(() -> CognitiveMix.parse("REMEMBER:0,UNDERSTAND:0,APPLY:0,ANALYZE:0,EVALUATE:0"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 모르는_유형이나_잘못된_모양은_예외다() {
        assertThatThrownBy(() -> CognitiveMix.parse("CREATE:1,REMEMBER:1,UNDERSTAND:1,APPLY:1,ANALYZE:1,EVALUATE:1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CognitiveMix.parse("REMEMBER=1,UNDERSTAND:1,APPLY:1,ANALYZE:1,EVALUATE:1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 같은_유형이_두_번이거나_가중치가_음수면_예외다() {
        assertThatThrownBy(() -> CognitiveMix.parse("REMEMBER:1,REMEMBER:1,UNDERSTAND:1,APPLY:1,ANALYZE:1,EVALUATE:1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CognitiveMix.parse("REMEMBER:-1,UNDERSTAND:1,APPLY:1,ANALYZE:1,EVALUATE:1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 유형 순서대로(REMEMBER, UNDERSTAND, APPLY, ANALYZE, EVALUATE) 다섯 값을 받아 맵으로 만든다
    private static Map<CognitiveType, Integer> byType(int remember, int understand, int apply, int analyze, int evaluate) {
        Map<CognitiveType, Integer> map = new EnumMap<>(CognitiveType.class);
        map.put(CognitiveType.REMEMBER, remember);
        map.put(CognitiveType.UNDERSTAND, understand);
        map.put(CognitiveType.APPLY, apply);
        map.put(CognitiveType.ANALYZE, analyze);
        map.put(CognitiveType.EVALUATE, evaluate);
        return map;
    }

    private static final Map<CognitiveType, Integer> NORMAL_WEIGHT = byType(2, 2, 2, 2, 2);
    private static final Map<CognitiveType, Integer> HARD_WEIGHT = byType(1, 1, 3, 3, 2);

    @Test
    void 상한에_걸리지_않으면_가중치_비율대로_나눈다() {
        assertThat(CognitiveMix.allocate(HARD_WEIGHT, 10, byType(10, 10, 10, 10, 10))).containsExactly(
                entry(CognitiveType.REMEMBER, 1),
                entry(CognitiveType.UNDERSTAND, 1),
                entry(CognitiveType.APPLY, 3),
                entry(CognitiveType.ANALYZE, 3),
                entry(CognitiveType.EVALUATE, 2));
    }

    // 분석과 평가의 재료가 없는 자료는 그 몫을 나머지 유형이 가중치 비율대로 나눠 받는다
    @Test
    void 재료가_없는_유형은_빠지고_그_몫은_다른_유형이_나눠_받는다() {
        assertThat(CognitiveMix.allocate(HARD_WEIGHT, 10, byType(12, 5, 7, 0, 0))).containsExactly(
                entry(CognitiveType.REMEMBER, 2),
                entry(CognitiveType.UNDERSTAND, 2),
                entry(CognitiveType.APPLY, 6));
    }

    // 이해는 재료가 둘뿐이라 3 대신 2 만 받고, 넘친 1 은 남은 기억과 적용이 다시 나눈다
    @Test
    void 나누는_중에_상한에_닿으면_넘친_몫을_다시_나눈다() {
        assertThat(CognitiveMix.allocate(NORMAL_WEIGHT, 10, byType(12, 2, 7, 0, 0))).containsExactly(
                entry(CognitiveType.REMEMBER, 3),
                entry(CognitiveType.UNDERSTAND, 2),
                entry(CognitiveType.APPLY, 5));
    }

    // 개념이 적은 자료는 상한을 다 써도 문제 수에 못 미친다. 그만큼 덜 낸다
    @Test
    void 상한을_모두_더해도_모자라면_상한만큼만_낸다() {
        assertThat(CognitiveMix.allocate(NORMAL_WEIGHT, 10, byType(3, 1, 2, 0, 0))).containsExactly(
                entry(CognitiveType.REMEMBER, 3),
                entry(CognitiveType.UNDERSTAND, 1),
                entry(CognitiveType.APPLY, 2));
    }

    @Test
    void 낼_수_있는_유형이_없으면_비어_있다() {
        assertThat(CognitiveMix.allocate(NORMAL_WEIGHT, 10, byType(0, 0, 0, 0, 0))).isEmpty();
    }

    // 3 을 1:1:2:1 로 나누면 0.6, 0.6, 1.2, 0.6 이다. 정수 몫 1(적용)을 주고 남은 2 는 소수 부분이 큰 쪽부터 준다.
    // 셋이 0.6 으로 같고 가중치도 같아, 높은 유형인 분석과 이해가 받는다
    @Test
    void 남는_몫은_소수_부분이_큰_유형부터_같으면_높은_유형부터_받는다() {
        assertThat(CognitiveMix.allocate(byType(1, 1, 2, 1, 0), 3, byType(10, 10, 10, 10, 10))).containsExactly(
                entry(CognitiveType.UNDERSTAND, 1),
                entry(CognitiveType.APPLY, 1),
                entry(CognitiveType.ANALYZE, 1));
    }

    // 2 를 3:1 로 나누면 1.5, 0.5 라 소수 부분이 같다. 이때는 높은 유형보다 가중치가 큰 유형이 먼저다
    @Test
    void 소수_부분이_같으면_가중치가_큰_유형이_먼저_받는다() {
        assertThat(CognitiveMix.allocate(byType(3, 0, 1, 0, 0), 2, byType(10, 10, 10, 10, 10)))
                .containsExactly(entry(CognitiveType.REMEMBER, 2));
    }

    // 가중치 0 은 그 난이도에서 내지 않는 유형이다. 재료가 있어도, 다른 유형이 넘쳐도 받지 않는다
    @Test
    void 가중치가_0_인_유형은_재료가_있어도_받지_않는다() {
        assertThat(CognitiveMix.allocate(byType(1, 1, 0, 0, 0), 4, byType(1, 10, 10, 10, 10))).containsExactly(
                entry(CognitiveType.REMEMBER, 1),
                entry(CognitiveType.UNDERSTAND, 3));
    }
}
