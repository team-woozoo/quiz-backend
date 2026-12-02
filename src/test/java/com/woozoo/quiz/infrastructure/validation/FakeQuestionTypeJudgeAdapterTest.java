package com.woozoo.quiz.infrastructure.validation;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.port.JudgedQuestionType;
import com.woozoo.quiz.quiz.port.QuestionToJudgeType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

// 가짜 판정은 주기마다 문제 첫머리를 어느 문제와도 맞지 않게 적어, 그 판정이 버려지게 한다
class FakeQuestionTypeJudgeAdapterTest {

    private static QuestionToJudgeType question(int index) {
        return new QuestionToJudgeType(index, "문제" + index + " 의 내용", "인용", "해설", List.of(), "청크");
    }

    private static List<QuestionToJudgeType> questions(int count) {
        return IntStream.range(0, count).mapToObj(FakeQuestionTypeJudgeAdapterTest::question).toList();
    }

    // 첫머리가 보낸 문제의 앞부분과 맞지 않는 판정의 번호
    private static List<Integer> mismatchedIndexes(List<QuestionToJudgeType> sent, List<JudgedQuestionType> judged) {
        return judged.stream()
                .filter(verdict -> !sent.get(verdict.index()).content().startsWith(verdict.contentHead()))
                .map(JudgedQuestionType::index)
                .toList();
    }

    @Test
    void 주기마다_한_문제의_첫머리를_맞지_않게_적는다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(5);
        List<QuestionToJudgeType> sent = questions(10);

        assertThat(mismatchedIndexes(sent, adapter.judge(sent))).containsExactly(4, 9);
    }

    @Test
    void 주기보다_문제가_적으면_모두_첫머리가_맞는다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(5);
        List<QuestionToJudgeType> sent = questions(4);

        assertThat(mismatchedIndexes(sent, adapter.judge(sent))).isEmpty();
    }

    @Test
    void 주기가_0_이면_모두_첫머리가_맞는다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(0);
        List<QuestionToJudgeType> sent = questions(10);

        assertThat(mismatchedIndexes(sent, adapter.judge(sent))).isEmpty();
    }

    // 맞지 않게 적은 첫머리가 다른 문제와 맞으면, 판정이 그 문제로 옮겨 붙어 엉뚱한 문제가 빠진다
    @Test
    void 맞지_않게_적은_첫머리는_어느_문제와도_맞지_않는다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(5);
        List<QuestionToJudgeType> sent = questions(10);

        JudgedQuestionType mismatched = adapter.judge(sent).get(4);

        assertThat(sent).noneMatch(question -> question.content().startsWith(mismatched.contentHead()));
    }

    @Test
    void 긴_문제는_앞_50자를_첫머리로_적는다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(0);
        String content = "가".repeat(80);

        JudgedQuestionType judged = adapter.judge(List.of(
                new QuestionToJudgeType(0, content, "인용", "해설", List.of(), "청크"))).getFirst();

        assertThat(judged.contentHead()).isEqualTo("가".repeat(50));
    }

    // 가짜 생성기가 모든 문제를 REMEMBER 로 내므로, 버려지지 않은 판정은 받은 이름표 그대로 저장된다
    @Test
    void 모든_문제를_REMEMBER_로_판정한다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(5);

        assertThat(adapter.judge(questions(10))).extracting(JudgedQuestionType::cognitiveType)
                .containsOnly(CognitiveType.REMEMBER);
    }

    @Test
    void 받은_문제마다_판정을_하나씩_돌려준다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(5);

        assertThat(adapter.judge(questions(3))).extracting(JudgedQuestionType::index).containsExactly(0, 1, 2);
    }

    @Test
    void 주기는_목록_위치가_아니라_받은_번호로_센다() {
        FakeQuestionTypeJudgeAdapter adapter = new FakeQuestionTypeJudgeAdapter(5);
        List<QuestionToJudgeType> sent = List.of(question(4));

        JudgedQuestionType judged = adapter.judge(sent).getFirst();

        assertThat(sent.getFirst().content()).doesNotStartWith(judged.contentHead());
    }
}
