package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.port.GeneratedOption;
import com.woozoo.quiz.quiz.port.GeneratedQuestion;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.JudgedQuestionType;
import com.woozoo.quiz.quiz.port.QuestionToJudgeType;
import com.woozoo.quiz.quiz.port.QuestionTypeJudgeException;
import com.woozoo.quiz.quiz.port.QuestionTypeJudgePort;
import com.woozoo.quiz.quiz.port.SourceChunk;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class QuestionTypeJudgerTest {

    private static final List<SourceChunk> CHUNKS = List.of(
            new SourceChunk(1, "TCP는 연결 지향 프로토콜이다."),
            new SourceChunk(2, "UDP는 비연결형 프로토콜이다."));

    private final QuestionTypeJudgePort port = mock(QuestionTypeJudgePort.class);
    private final QuestionTypeJudger judger = new QuestionTypeJudger(port);

    private static GeneratedQuestion question(String content, CognitiveType type, int chunkSeq) {
        return question(1, content, type, chunkSeq);
    }

    private static GeneratedQuestion question(int conceptNo, String content, CognitiveType type, int chunkSeq) {
        return new GeneratedQuestion(conceptNo, content, "인용", type, "해설",
                List.of(new GeneratedOption("O", true), new GeneratedOption("X", false)), chunkSeq);
    }

    private static GeneratedQuiz quiz(GeneratedQuestion... questions) {
        return new GeneratedQuiz(List.of(questions));
    }

    // 첫머리를 대조하지 않는 테스트는 첫머리를 비워, 적힌 번호만으로 짝을 맞추게 한다
    private static JudgedQuestionType judged(int index, CognitiveType type) {
        return new JudgedQuestionType(index, null, null, type);
    }

    private static JudgedQuestionType judged(int index, String contentHead, CognitiveType type) {
        return new JudgedQuestionType(index, contentHead, null, type);
    }

    private static List<CognitiveType> typesOf(GeneratedQuiz quiz) {
        return quiz.questions().stream()
                .map(GeneratedQuestion::cognitiveType)
                .toList();
    }

    private static List<String> contentsOf(GeneratedQuiz quiz) {
        return quiz.questions().stream()
                .map(GeneratedQuestion::content)
                .toList();
    }

    // 일치한 문제는 그대로, 다른 문제는 판정 유형으로 바꿔 모두 남긴다
    @Test
    void 판정이_다르면_판정_유형으로_바꿔_남긴다() {
        GeneratedQuiz quiz = quiz(
                question("문제0", CognitiveType.REMEMBER, 1),
                question("문제1", CognitiveType.APPLY, 1),
                question("문제2", CognitiveType.UNDERSTAND, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(0, CognitiveType.REMEMBER),
                judged(1, CognitiveType.UNDERSTAND),
                judged(2, CognitiveType.UNDERSTAND)));

        GeneratedQuiz result = judger.judge(CHUNKS, quiz);

        assertThat(contentsOf(result)).containsExactly("문제0", "문제1", "문제2");
        assertThat(typesOf(result)).containsExactly(
                CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.UNDERSTAND);
    }

    // 생성기가 이름표를 낮게 붙인 경우다. 판정이 높게 봐도 판정 유형으로 저장한다
    @Test
    void 판정이_더_높은_유형이어도_판정_유형으로_바꾼다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.UNDERSTAND, 1));
        given(port.judge(any())).willReturn(List.of(judged(0, CognitiveType.APPLY)));

        assertThat(typesOf(judger.judge(CHUNKS, quiz))).containsExactly(CognitiveType.APPLY);
    }

    // 문제 수를 맞추는 것을 비율보다 앞에 두어, 기억으로 떨어져도 버리지 않는다
    @Test
    void 판정이_기억이어도_기억으로_바꿔_남긴다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.APPLY, 1));
        given(port.judge(any())).willReturn(List.of(judged(0, CognitiveType.REMEMBER)));

        assertThat(typesOf(judger.judge(CHUNKS, quiz))).containsExactly(CognitiveType.REMEMBER);
    }

    // 저장할 때 개념 번호로 개념 id 를 찾으므로, 유형을 바꿔도 유형 말고는 받은 그대로여야 한다
    @Test
    void 유형을_바꾼_문제도_유형_말고는_받은_그대로다() {
        GeneratedQuestion kept = question(2, "문제0", CognitiveType.REMEMBER, 2);
        GeneratedQuestion relabeled = question(1, "문제1", CognitiveType.APPLY, 1);
        given(port.judge(any())).willReturn(List.of(
                judged(0, CognitiveType.REMEMBER),
                judged(1, CognitiveType.REMEMBER)));

        GeneratedQuiz result = judger.judge(CHUNKS, quiz(kept, relabeled));

        assertThat(result.questions()).containsExactly(kept, relabeled.withJudgedType(CognitiveType.REMEMBER));
        assertThat(result.questions().get(1)).usingRecursiveComparison().ignoringFields("cognitiveType")
                .isEqualTo(relabeled);
    }

    @Test
    void 판정이_하나도_없으면_빈_퀴즈를_돌려준다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.APPLY, 1));
        given(port.judge(any())).willReturn(List.of());

        assertThat(judger.judge(CHUNKS, quiz).questions()).isEmpty();
    }

    // 판정 번호가 개념마다 0 으로 돌아가면 다른 개념의 문제와 판정이 섞인다
    @Test
    void 판정_번호는_개념을_넘어_이어진다() {
        GeneratedQuiz quiz = quiz(
                question(1, "문제0", CognitiveType.REMEMBER, 1),
                question(1, "문제1", CognitiveType.REMEMBER, 1),
                question(2, "문제2", CognitiveType.APPLY, 2));
        given(port.judge(any())).willReturn(List.of(
                judged(0, CognitiveType.REMEMBER),
                judged(1, CognitiveType.UNDERSTAND),
                judged(2, CognitiveType.APPLY)));

        GeneratedQuiz result = judger.judge(CHUNKS, quiz);

        assertThat(typesOf(result)).containsExactly(
                CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY);
    }

    @Test
    void 응답_순서가_달라도_번호로_문제를_찾는다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.REMEMBER, 1),
                question("문제1", CognitiveType.APPLY, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(1, CognitiveType.APPLY),
                judged(0, CognitiveType.REMEMBER)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz))).containsExactly("문제0", "문제1");
    }

    // 위치로 비교하면 빠진 문제 뒤의 판정이 한 칸씩 밀려 맞는 문제까지 떨어진다
    @Test
    void 판정이_빠진_문제만_뺀다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.REMEMBER, 1),
                question("문제1", CognitiveType.UNDERSTAND, 1),
                question("문제2", CognitiveType.APPLY, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(0, CognitiveType.REMEMBER),
                judged(2, CognitiveType.APPLY)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz))).containsExactly("문제0", "문제2");
    }

    // 어느 쪽이 그 문제의 판정인지 알 수 없어, 먼저 온 쪽을 고르지 않는다
    @Test
    void 같은_문제를_가리키는_판정이_둘이면_그_문제는_뺀다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.REMEMBER, 1),
                question("문제1", CognitiveType.REMEMBER, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(0, CognitiveType.REMEMBER),
                judged(0, CognitiveType.APPLY),
                judged(1, CognitiveType.REMEMBER)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz))).containsExactly("문제1");
    }

    // 모델이 한 문제를 판정하고 옆 문제의 번호를 적은 경우다. 이유와 유형은 첫머리를 옮긴 문제의 것이다
    @Test
    void 번호를_잘못_적은_판정은_첫머리가_맞는_문제로_옮겨_붙인다() {
        GeneratedQuiz quiz = quiz(question("TCP는 어떤 프로토콜인가?", CognitiveType.REMEMBER, 1),
                question("UDP는 어떤 프로토콜인가?", CognitiveType.APPLY, 2));
        given(port.judge(any())).willReturn(List.of(
                judged(1, "TCP는 어떤", CognitiveType.REMEMBER),
                judged(0, "UDP는 어떤", CognitiveType.APPLY)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz)))
                .containsExactly("TCP는 어떤 프로토콜인가?", "UDP는 어떤 프로토콜인가?");
    }

    @Test
    void 첫머리가_어느_문제와도_맞지_않으면_판정을_버린다() {
        GeneratedQuiz quiz = quiz(question("TCP는 어떤 프로토콜인가?", CognitiveType.REMEMBER, 1),
                question("UDP는 어떤 프로토콜인가?", CognitiveType.REMEMBER, 2));
        given(port.judge(any())).willReturn(List.of(
                judged(0, "TCP는 어떤", CognitiveType.REMEMBER),
                judged(1, "IP는 어떤", CognitiveType.REMEMBER)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz))).containsExactly("TCP는 어떤 프로토콜인가?");
    }

    // 첫머리만으로는 어느 문제인지 가를 수 없을 때다. 적힌 번호의 문제도 그 첫머리로 시작하니 번호가 맞을 수 있다
    @Test
    void 첫머리가_여러_문제와_맞으면_적힌_번호를_믿는다() {
        GeneratedQuiz quiz = quiz(question("다음 코드의 출력은? A", CognitiveType.REMEMBER, 1),
                question("다음 코드의 출력은? B", CognitiveType.APPLY, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(0, "다음 코드의", CognitiveType.REMEMBER),
                judged(1, "다음 코드의", CognitiveType.APPLY)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz)))
                .containsExactly("다음 코드의 출력은? A", "다음 코드의 출력은? B");
    }

    // 적힌 번호의 문제는 첫머리로 시작하지 않고, 다른 문제 여럿이 그 첫머리로 시작하면 어디로 옮길지 모른다
    @Test
    void 적힌_번호가_맞지_않고_첫머리가_여러_문제와_맞으면_판정을_버린다() {
        GeneratedQuiz quiz = quiz(question("TCP는 어떤 프로토콜인가?", CognitiveType.REMEMBER, 1),
                question("다음 코드의 출력은? A", CognitiveType.REMEMBER, 1),
                question("다음 코드의 출력은? B", CognitiveType.REMEMBER, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(0, "다음 코드의", CognitiveType.REMEMBER),
                judged(1, "다음 코드의 출력은? A", CognitiveType.REMEMBER),
                judged(2, "다음 코드의 출력은? B", CognitiveType.REMEMBER)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz)))
                .containsExactly("다음 코드의 출력은? A", "다음 코드의 출력은? B");
    }

    // 모델이 옮겨 적으며 줄바꿈을 공백으로 바꾸는 일은 흔하다
    @Test
    void 공백과_줄바꿈이_달라도_첫머리를_맞춘다() {
        GeneratedQuiz quiz = quiz(question("다음 코드를 보자.\n\nint a = 1;", CognitiveType.REMEMBER, 1));
        given(port.judge(any())).willReturn(List.of(judged(0, "다음 코드를  보자. int a", CognitiveType.REMEMBER)));

        assertThat(judger.judge(CHUNKS, quiz).questions()).hasSize(1);
    }

    // 빈 첫머리는 모든 문제와 맞아, 문제가 하나뿐이면 다른 번호의 판정이 그 문제로 옮겨 붙을 수 있다
    @Test
    void 첫머리가_비어_있으면_적힌_번호만_믿는다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.REMEMBER, 1));
        given(port.judge(any())).willReturn(List.of(judged(3, "", CognitiveType.REMEMBER)));

        assertThat(judger.judge(CHUNKS, quiz).questions()).isEmpty();
    }

    @Test
    void 보내지_않은_번호의_판정은_무시한다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.REMEMBER, 1));
        given(port.judge(any())).willReturn(List.of(
                judged(0, CognitiveType.REMEMBER),
                judged(7, CognitiveType.APPLY)));

        assertThat(contentsOf(judger.judge(CHUNKS, quiz))).containsExactly("문제0");
    }

    @Test
    void 문제마다_번호와_근거_청크의_본문을_붙여_보낸다() {
        GeneratedQuiz quiz = quiz(
                question("문제0", CognitiveType.REMEMBER, 1),
                question("문제1", CognitiveType.REMEMBER, 2));
        given(port.judge(any())).willReturn(List.of());

        judger.judge(CHUNKS, quiz);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<QuestionToJudgeType>> sent = ArgumentCaptor.forClass(List.class);
        verify(port).judge(sent.capture());
        assertThat(sent.getValue()).extracting(QuestionToJudgeType::index).containsExactly(0, 1);
        assertThat(sent.getValue()).extracting(QuestionToJudgeType::content).containsExactly("문제0", "문제1");
        assertThat(sent.getValue()).extracting(QuestionToJudgeType::sourceChunk)
                .containsExactly("TCP는 연결 지향 프로토콜이다.", "UDP는 비연결형 프로토콜이다.");
    }

    @Test
    void 문제가_없으면_판정을_부르지_않는다() {
        GeneratedQuiz empty = quiz();

        assertThat(judger.judge(CHUNKS, empty)).isSameAs(empty);
        verify(port, never()).judge(any());
    }

    @Test
    void 판정이_실패하면_받은_퀴즈를_그대로_돌려준다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.APPLY, 1));
        given(port.judge(any())).willThrow(new QuestionTypeJudgeException("호출 실패"));

        assertThat(judger.judge(CHUNKS, quiz)).isSameAs(quiz);
    }

    // 호출 실패만 살린다. 코드 버그까지 삼키면 라벨을 확인하지 않은 채 저장되는 것을 알아챌 수 없다
    @Test
    void 판정_실패가_아닌_오류는_그대로_올린다() {
        GeneratedQuiz quiz = quiz(question("문제0", CognitiveType.APPLY, 1));
        given(port.judge(any())).willThrow(new IllegalStateException("버그"));

        assertThatThrownBy(() -> judger.judge(CHUNKS, quiz))
                .isInstanceOf(IllegalStateException.class);
    }
}
