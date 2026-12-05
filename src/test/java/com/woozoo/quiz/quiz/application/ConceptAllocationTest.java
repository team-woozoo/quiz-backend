package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.application.ConceptAllocation.ConceptQuota;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static com.woozoo.quiz.quiz.domain.CognitiveType.ANALYZE;
import static com.woozoo.quiz.quiz.domain.CognitiveType.APPLY;
import static com.woozoo.quiz.quiz.domain.CognitiveType.EVALUATE;
import static com.woozoo.quiz.quiz.domain.CognitiveType.REMEMBER;
import static com.woozoo.quiz.quiz.domain.CognitiveType.UNDERSTAND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class ConceptAllocationTest {

    private static final Map<CognitiveType, Integer> EVEN =
            Map.of(REMEMBER, 2, UNDERSTAND, 2, APPLY, 2, ANALYZE, 2, EVALUATE, 2);
    // OX 는 분석·평가를 내지 않아 가중치가 0 이다
    private static final Map<CognitiveType, Integer> OX =
            Map.of(REMEMBER, 2, UNDERSTAND, 2, APPLY, 2, ANALYZE, 0, EVALUATE, 0);

    // 개념마다 따로 나누면 둘 다 기억·이해·적용을 받는다. 퀴즈 전체로 나누면 분석·평가도 들어간다
    @Test
    void 여러_개념에_퀴즈_전체의_유형을_나눠_준다() {
        Map<Integer, Map<CognitiveType, Integer>> result = ConceptAllocation.allocate(List.of(
                quota(1, 3, REMEMBER, UNDERSTAND, APPLY, ANALYZE, EVALUATE),
                quota(2, 3, REMEMBER, UNDERSTAND, APPLY, ANALYZE, EVALUATE)), EVEN, 1);

        assertThat(sum(result.get(1))).isEqualTo(3);
        assertThat(sum(result.get(2))).isEqualTo(3);
        // 한 개념이 같은 유형을 둘 받지 않는다
        assertThat(result.values()).allSatisfy(counts -> assertThat(counts.values()).allMatch(count -> count == 1));
        assertThat(result.values().stream().anyMatch(counts -> counts.containsKey(ANALYZE))).isTrue();
        assertThat(result.values().stream().anyMatch(counts -> counts.containsKey(EVALUATE))).isTrue();
    }

    // 분석은 2번 개념만 낼 수 있다. 이해를 먼저 나누면 2번의 칸이 이해에 찰 수 있어, 드문 유형부터 나눈다
    @Test
    void 낼_수_있는_개념이_적은_유형부터_그_개념에_준다() {
        Map<Integer, Map<CognitiveType, Integer>> result = ConceptAllocation.allocate(List.of(
                quota(1, 3, REMEMBER, UNDERSTAND),
                quota(2, 3, REMEMBER, UNDERSTAND, ANALYZE)), EVEN, 1);

        assertThat(result.get(2)).containsEntry(ANALYZE, 1);
        assertThat(sum(result.get(1))).isEqualTo(3);
        assertThat(sum(result.get(2))).isEqualTo(3);
    }

    // 기억만 낼 수 있는 개념도 빠지지 않고 몫만큼 받는다
    @Test
    void 다른_유형이_모자란_칸은_기억으로_채운다() {
        Map<Integer, Map<CognitiveType, Integer>> result = ConceptAllocation.allocate(List.of(
                quota(1, 3, REMEMBER),
                quota(2, 3, REMEMBER, UNDERSTAND, APPLY)), OX, 1);

        assertThat(result.get(1)).containsExactly(entry(REMEMBER, 3));
        assertThat(result.get(2)).containsExactly(entry(REMEMBER, 1), entry(UNDERSTAND, 1), entry(APPLY, 1));
    }

    @Test
    void 가중치_0_인_유형은_낼_수_있어도_주지_않는다() {
        Map<Integer, Map<CognitiveType, Integer>> result = ConceptAllocation.allocate(List.of(
                quota(1, 3, REMEMBER, UNDERSTAND, APPLY, ANALYZE, EVALUATE),
                quota(2, 3, REMEMBER, UNDERSTAND, APPLY, ANALYZE, EVALUATE)), OX, 1);

        assertThat(result.values()).allSatisfy(counts -> assertThat(counts).doesNotContainKeys(ANALYZE, EVALUATE));
        assertThat(sum(result.get(1)) + sum(result.get(2))).isEqualTo(6);
    }

    // 개념 하나짜리는 5문제에 유형당 2개까지 받는다
    @Test
    void 개념이_하나면_유형_상한까지_한_개념에_준다() {
        Map<Integer, Map<CognitiveType, Integer>> result = ConceptAllocation.allocate(List.of(
                quota(1, 5, REMEMBER, ANALYZE, EVALUATE)), EVEN, 2);

        assertThat(result.get(1)).containsExactly(entry(REMEMBER, 1), entry(ANALYZE, 2), entry(EVALUATE, 2));
    }

    // 페이지가 적어 몫이 작은 개념은 몫만큼만 받는다. 결과는 고른 순서를 지킨다
    @Test
    void 개념마다_몫을_넘지_않고_고른_순서를_지킨다() {
        Map<Integer, Map<CognitiveType, Integer>> result = ConceptAllocation.allocate(List.of(
                quota(7, 1, REMEMBER, UNDERSTAND, APPLY),
                quota(3, 3, REMEMBER, UNDERSTAND, APPLY)), EVEN, 1);

        assertThat(result.keySet()).containsExactly(7, 3);
        assertThat(sum(result.get(7))).isEqualTo(1);
        assertThat(sum(result.get(3))).isEqualTo(3);
    }

    private static ConceptQuota quota(int conceptNo, int quota, CognitiveType first, CognitiveType... rest) {
        return new ConceptQuota(conceptNo, quota, EnumSet.of(first, rest));
    }

    private static int sum(Map<CognitiveType, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }
}
