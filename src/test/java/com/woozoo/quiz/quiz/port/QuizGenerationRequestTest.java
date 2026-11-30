package com.woozoo.quiz.quiz.port;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.domain.SourceScope;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuizGenerationRequestTest {

    private static final List<SourceChunk> CHUNKS = List.of(
            new SourceChunk(1, "TCP는 연결 지향 프로토콜이다."),
            new SourceChunk(2, "UDP는 비연결형이다."),
            new SourceChunk(3, "혼잡 제어는 보내는 양을 줄인다."));

    // 1번은 기억과 적용, 2번은 기억만, 3번은 기억, 이해, 적용을 허용한다
    private static final AssignedConcept TCP = new AssignedConcept(1, "TCP", "연결 지향 전송이다.",
            List.of(1), List.of(ConceptTag.RULE), 2,
            EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY));
    private static final AssignedConcept UDP = new AssignedConcept(2, "UDP", "비연결형 전송이다.",
            List.of(2), List.of(), 0,
            EnumSet.of(CognitiveType.REMEMBER));
    private static final AssignedConcept CONGESTION = new AssignedConcept(3, "혼잡 제어", "보내는 양을 조절한다.",
            List.of(3), List.of(ConceptTag.CONDITION), 1,
            EnumSet.of(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY));

    private static Map<CognitiveType, Integer> counts() {
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 3);
        counts.put(CognitiveType.UNDERSTAND, 1);
        counts.put(CognitiveType.APPLY, 2);
        return counts;
    }

    private static QuizGenerationRequest normal() {
        return QuizGenerationRequest.forNormal(CHUNKS, QuizFormat.MULTIPLE_CHOICE, Difficulty.NORMAL, 6,
                counts(), List.of(TCP, UDP, CONGESTION), SourceScope.GROUNDED);
    }

    @Test
    void 그_유형의_개수만_문제_수와_유형별_개수로_남긴다() {
        QuizGenerationRequest typed = normal().forType(CognitiveType.APPLY);

        assertThat(typed.questionCount()).isEqualTo(2);
        assertThat(typed.cognitiveTypeCounts()).containsExactly(Map.entry(CognitiveType.APPLY, 2));
    }

    @Test
    void 그_유형을_허용하는_개념만_남기고_번호는_그대로_둔다() {
        QuizGenerationRequest typed = normal().forType(CognitiveType.APPLY);

        assertThat(typed.assignedConcepts()).containsExactly(TCP, CONGESTION);
        assertThat(typed.assignedConcepts()).extracting(AssignedConcept::no).containsExactly(1, 3);
    }

    @Test
    void 모든_개념이_허용하는_유형이면_개념을_모두_남긴다() {
        QuizGenerationRequest typed = normal().forType(CognitiveType.REMEMBER);

        assertThat(typed.assignedConcepts()).containsExactly(TCP, UDP, CONGESTION);
    }

    @Test
    void 자료_형식_난이도_범위는_그대로_넘기고_일반_퀴즈면_focus_는_비어_있다() {
        QuizGenerationRequest typed = normal().forType(CognitiveType.UNDERSTAND);

        assertThat(typed.chunks()).isEqualTo(CHUNKS);
        assertThat(typed.format()).isEqualTo(QuizFormat.MULTIPLE_CHOICE);
        assertThat(typed.difficulty()).isEqualTo(Difficulty.NORMAL);
        assertThat(typed.scope()).isEqualTo(SourceScope.GROUNDED);
        assertThat(typed.focus()).isNull();
    }

    @Test
    void 약점_퀴즈는_겨냥한_개념과_focus_를_그대로_둔다() {
        ConceptFocus focus = new ConceptFocus("혼잡 제어", "보내는 양을 조절한다.", List.of("혼잡 제어는 무엇을 줄이는가?"));
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 2);
        counts.put(CognitiveType.APPLY, 1);
        QuizGenerationRequest weakness = QuizGenerationRequest.forWeakness(CHUNKS, QuizFormat.OX, Difficulty.EASY, 3,
                counts, focus, List.of(ConceptTag.RULE), EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY));

        QuizGenerationRequest typed = weakness.forType(CognitiveType.APPLY);

        assertThat(typed.focus()).isEqualTo(focus);
        assertThat(typed.assignedConcepts()).isEqualTo(weakness.assignedConcepts());
        assertThat(typed.questionCount()).isEqualTo(1);
        assertThat(typed.cognitiveTypeCounts()).containsExactly(Map.entry(CognitiveType.APPLY, 1));
    }

    @Test
    void 나눠도_원래_요청은_바뀌지_않는다() {
        QuizGenerationRequest request = normal();

        request.forType(CognitiveType.APPLY);

        assertThat(request.questionCount()).isEqualTo(6);
        assertThat(request.cognitiveTypeCounts()).isEqualTo(counts());
        assertThat(request.assignedConcepts()).containsExactly(TCP, UDP, CONGESTION);
    }

    @Test
    void 요청에_없는_유형이면_막는다() {
        assertThatThrownBy(() -> normal().forType(CognitiveType.EVALUATE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("EVALUATE");
    }
}
