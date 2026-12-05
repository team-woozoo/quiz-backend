package com.woozoo.quiz.infrastructure.generation;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.port.ConceptFocus;
import com.woozoo.quiz.quiz.port.ConceptSelection;
import com.woozoo.quiz.quiz.port.AssignedConcept;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.woozoo.quiz.quiz.port.SourceChunk;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class QuizGenerationUserMessageTest {

    // 워커가 넘기는 것과 같이 유형 순서대로 담는다
    private static Map<CognitiveType, Integer> mix() {
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 2);
        counts.put(CognitiveType.UNDERSTAND, 2);
        counts.put(CognitiveType.APPLY, 3);
        counts.put(CognitiveType.ANALYZE, 2);
        counts.put(CognitiveType.EVALUATE, 1);
        return counts;
    }

    @Test
    void 유형별_개수가_없으면_cognitiveTypes_줄을_쓰지_않는다() {
        QuizGenerationRequest request = QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(1, "IP는 패킷을 전달한다.")), QuizFormat.OX, Difficulty.EASY, 5, Map.of(), List.of());

        assertThat(QuizGenerationUserMessage.from(request).instructions()).doesNotContain("cognitiveTypes");
    }

    // 자료는 앞 메시지에, 개념과 조건은 뒤 메시지에 둔다. 조건은 답 바로 앞인 뒤 메시지의 끝에 온다
    @Test
    void 자료와_개념_조건을_두_메시지로_나눠_적는다() {
        QuizGenerationRequest request = QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다.\n신뢰성 있는 전송을 보장한다."),
                        new SourceChunk(2, "UDP는 비연결형이다.")),
                QuizFormat.MULTIPLE_CHOICE, Difficulty.HARD, 10, mix(),
                List.of(new AssignedConcept(1, "TCP 3-way handshake", "연결을 맺는 과정이다.",
                                List.of(1), List.of(ConceptTag.RULE, ConceptTag.CONTRAST), 2,
                                EnumSet.of(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY)),
                        new AssignedConcept(2, "UDP", "비연결형 전송이다.", List.of(2), List.of(), 0,
                                EnumSet.of(CognitiveType.REMEMBER))));

        QuizGenerationUserMessage.Parts parts = QuizGenerationUserMessage.from(request);

        assertThat(parts.material()).isEqualTo("""
                <material>
                <chunk seq="1">
                TCP는 연결 지향 프로토콜이다.
                신뢰성 있는 전송을 보장한다.
                </chunk>
                <chunk seq="2">
                UDP는 비연결형이다.
                </chunk>
                </material>
                """);
        assertThat(parts.instructions()).isEqualTo("""
                <concepts>
                <concept no="1" chunkSeqs="1" tags="RULE,CONTRAST" allowedTypes="REMEMBER,UNDERSTAND,APPLY" askedCount="2">
                name: TCP 3-way handshake
                description: 연결을 맺는 과정이다.
                </concept>
                <concept no="2" chunkSeqs="2" tags="없음" allowedTypes="REMEMBER" askedCount="0">
                name: UDP
                description: 비연결형 전송이다.
                </concept>
                </concepts>

                <conditions>
                format: MULTIPLE_CHOICE
                difficulty: HARD
                questionCount: 10
                cognitiveTypes: REMEMBER 2, UNDERSTAND 2, APPLY 3, ANALYZE 2, EVALUATE 1
                </conditions>
                """);
    }

    // 몫마다 앞 메시지가 글자 그대로 같아야 그 앞부분을 캐시로 나눠 쓴다
    @Test
    void 유형별로_나눈_요청은_자료_메시지가_같고_뒤_메시지만_다르다() {
        Map<CognitiveType, Integer> counts = new EnumMap<>(CognitiveType.class);
        counts.put(CognitiveType.REMEMBER, 1);
        counts.put(CognitiveType.APPLY, 1);
        QuizGenerationRequest request = QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다."), new SourceChunk(2, "UDP는 비연결형이다.")),
                QuizFormat.MULTIPLE_CHOICE, Difficulty.NORMAL, 2, counts,
                List.of(new AssignedConcept(1, "TCP", "연결 지향", List.of(1), List.of(ConceptTag.RULE), 0,
                                EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY)),
                        new AssignedConcept(2, "UDP", "비연결형", List.of(2), List.of(), 0,
                                EnumSet.of(CognitiveType.REMEMBER))));

        QuizGenerationUserMessage.Parts remember = QuizGenerationUserMessage.from(request.forType(CognitiveType.REMEMBER));
        QuizGenerationUserMessage.Parts apply = QuizGenerationUserMessage.from(request.forType(CognitiveType.APPLY));

        assertThat(remember.material()).isEqualTo(apply.material());
        assertThat(remember.instructions()).isNotEqualTo(apply.instructions());
        assertThat(apply.material()).doesNotContain("<concepts>", "<conditions>");
    }

    // 개념이 여러 청크에 걸치면 청크 번호를 쉼표로 잇는다
    @Test
    void 개념의_청크_번호를_쉼표로_잇는다() {
        QuizGenerationRequest request = QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(1, "IP는 패킷을 전달한다.")), QuizFormat.OX, Difficulty.EASY, 5, Map.of(),
                List.of(new AssignedConcept(1, "IP", "패킷 전달", List.of(1, 4, 7), List.of(ConceptTag.RULE), 0,
                        EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY))));

        assertThat(QuizGenerationUserMessage.from(request).instructions())
                .contains("<concept no=\"1\" chunkSeqs=\"1,4,7\" tags=\"RULE\" allowedTypes=\"REMEMBER,APPLY\" askedCount=\"0\">");
    }

    // 약점 퀴즈는 개념 목록 대신 겨냥한 개념과 이미 낸 문제를 보낸다. 태그와 허용 유형은 겨냥한 개념의 것이다
    @Test
    void 겨냥한_개념이_있으면_개념_목록_대신_개념과_이미_낸_문제를_적는다() {
        QuizGenerationRequest request = QuizGenerationRequest.forWeakness(
                List.of(new SourceChunk(1, "TCP는 연결 지향 프로토콜이다.")), QuizFormat.OX, Difficulty.NORMAL, 5, Map.of(),
                new ConceptFocus("TCP 연결 과정", "연결을 맺는 과정이다.", List.of("TCP는 연결형인가?")),
                List.of(ConceptTag.RULE), EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY));

        String instructions = QuizGenerationUserMessage.from(request).instructions();

        assertThat(instructions).doesNotContain("<concepts>").contains("""
                <focus_concept tags="RULE" allowedTypes="REMEMBER,APPLY">
                name: TCP 연결 과정
                description: 연결을 맺는 과정이다.
                </focus_concept>

                <asked_questions>
                - TCP는 연결형인가?
                </asked_questions>

                <conditions>
                """);
    }

    @Test
    void 이미_낸_문제가_없으면_없음이라고_적는다() {
        QuizGenerationRequest request = QuizGenerationRequest.forWeakness(
                List.of(new SourceChunk(1, "IP는 패킷을 전달한다.")), QuizFormat.OX, Difficulty.NORMAL, 5, Map.of(),
                new ConceptFocus("IP", "패킷 전달", List.of()), List.of(), EnumSet.of(CognitiveType.REMEMBER));

        assertThat(QuizGenerationUserMessage.from(request).instructions()).contains("""
                <asked_questions>
                없음
                </asked_questions>
                """);
    }

    // <concepts> 의 askedCount 는 이미 낸 문제 수다. 고른 개념은 낼 문제 수를 count 로 따로 보낸다
    @Test
    void 고른_개념은_낼_문제_수와_이미_낸_문제를_함께_보낸다() {
        AssignedConcept tcp = new AssignedConcept(1, "TCP", "연결 지향 전송이다.", List.of(1, 2),
                List.of(ConceptTag.RULE), 0, EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY));
        AssignedConcept udp = new AssignedConcept(2, "UDP", "비연결형 전송이다.", List.of(3),
                List.of(), 0, EnumSet.of(CognitiveType.REMEMBER));
        QuizGenerationRequest request = QuizGenerationRequest.forConcepts(
                List.of(new SourceChunk(1, "TCP는 연결 지향이다."), new SourceChunk(2, "3-way handshake"),
                        new SourceChunk(3, "UDP는 비연결형이다.")),
                QuizFormat.OX, Difficulty.NORMAL, List.of(tcp, udp),
                new ConceptSelection(Map.of(
                        1, Map.of(CognitiveType.REMEMBER, 1, CognitiveType.APPLY, 1),
                        2, Map.of(CognitiveType.REMEMBER, 2)), List.of("TCP는 연결형인가?")));

        String instructions = QuizGenerationUserMessage.from(request).instructions();

        assertThat(instructions).doesNotContain("<concepts>").doesNotContain("<focus_concept").contains("""
                <selected_concepts>
                <concept no="1" chunkSeqs="1,2" tags="RULE" allowedTypes="REMEMBER,APPLY" count="2">
                name: TCP
                description: 연결 지향 전송이다.
                </concept>
                <concept no="2" chunkSeqs="3" tags="없음" allowedTypes="REMEMBER" count="2">
                name: UDP
                description: 비연결형 전송이다.
                </concept>
                </selected_concepts>

                <asked_questions>
                - TCP는 연결형인가?
                </asked_questions>

                <conditions>
                """).contains("questionCount: 4\n");
    }

    // 유형 하나로 나눈 몫에는 그 유형을 배분받은 개념만, 그 유형의 수로 나간다
    @Test
    void 고른_개념을_유형으로_나누면_그_유형의_수만_보낸다() {
        AssignedConcept tcp = new AssignedConcept(1, "TCP", "연결 지향 전송이다.", List.of(1),
                List.of(ConceptTag.RULE), 0, EnumSet.of(CognitiveType.REMEMBER, CognitiveType.APPLY));
        AssignedConcept udp = new AssignedConcept(2, "UDP", "비연결형 전송이다.", List.of(2),
                List.of(), 0, EnumSet.of(CognitiveType.REMEMBER));
        QuizGenerationRequest request = QuizGenerationRequest.forConcepts(
                List.of(new SourceChunk(1, "TCP는 연결 지향이다."), new SourceChunk(2, "UDP는 비연결형이다.")),
                QuizFormat.OX, Difficulty.NORMAL, List.of(tcp, udp),
                new ConceptSelection(Map.of(
                        1, Map.of(CognitiveType.REMEMBER, 1, CognitiveType.APPLY, 1),
                        2, Map.of(CognitiveType.REMEMBER, 2)), List.of()));

        String instructions = QuizGenerationUserMessage.from(request.forType(CognitiveType.APPLY)).instructions();

        assertThat(instructions)
                .contains("<concept no=\"1\" chunkSeqs=\"1\" tags=\"RULE\" allowedTypes=\"REMEMBER,APPLY\" count=\"1\">")
                .doesNotContain("no=\"2\"")
                .contains("cognitiveTypes: APPLY 1\n");
    }

    // 인용을 원문과 글자 그대로 대조하므로, 코드가 든 슬라이드의 기호와 공백도 바꾸지 않고 넣어야 한다
    @Test
    void 원문의_기호와_공백을_바꾸지_않는다() {
        String code = "if (a < b && c > 0) {\n    return \"ok\";\n}";
        QuizGenerationRequest request = QuizGenerationRequest.forNormal(
                List.of(new SourceChunk(3, code)), QuizFormat.OX, Difficulty.NORMAL, 1, Map.of(), List.of());

        assertThat(QuizGenerationUserMessage.from(request).material())
                .contains("<chunk seq=\"3\">\n" + code + "\n</chunk>");
    }
}
