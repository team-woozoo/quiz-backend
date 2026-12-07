package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.concept.persistence.MaterialConceptRepository;
import com.woozoo.quiz.global.error.BusinessException;
import com.woozoo.quiz.global.error.ErrorCode;
import com.woozoo.quiz.quiz.domain.ConceptQuestion;
import com.woozoo.quiz.quiz.domain.StoredOption;
import com.woozoo.quiz.quiz.domain.StoredQuiz;
import com.woozoo.quiz.quiz.persistence.QuizRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class QuizService {

    private final QuizRepository quizRepository;
    private final MaterialConceptRepository materialConceptRepository;

    public QuizService(QuizRepository quizRepository, MaterialConceptRepository materialConceptRepository) {
        this.quizRepository = quizRepository;
        this.materialConceptRepository = materialConceptRepository;
    }

    // 정답도 같이 내려줘 앱이 고르는 즉시 맞았는지 보여 준다. 기록에 남는 채점은 제출할 때 서버가 다시 한다.
    // 남의 퀴즈도 없는 퀴즈와 같은 404 로 답한다
    public QuizDetail getQuiz(long userId, long quizId) {
        StoredQuiz quiz = quizRepository.findById(quizId)
                .filter(found -> found.userId() == userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.QUIZ_NOT_FOUND));

        Map<Long, List<StoredOption>> optionsByQuestionId = quizRepository.findOptions(quizId).stream()
                .collect(Collectors.groupingBy(StoredOption::questionId));

        List<QuizDetail.QuestionDetail> questions = quizRepository.findQuestions(quizId).stream()
                .map(question -> new QuizDetail.QuestionDetail(
                        question, optionsByQuestionId.getOrDefault(question.id(), List.of())))
                .toList();

        return new QuizDetail(quiz, questions);
    }

    // 개념 하나로 만든 문제를 여러 퀴즈에서 모아 보기, 정답, 해설, 근거와 함께 준다. 풀이 기록은 붙이지 않는다.
    // 남의 개념도 없는 개념과 같은 404 로 답하고, 내 개념인데 문제가 아직 없으면 빈 목록이다
    public List<ConceptQuestionDetail> getConceptQuestions(long userId, long conceptId) {
        if (!materialConceptRepository.existsOwnedBy(conceptId, userId)) {
            throw new BusinessException(ErrorCode.CONCEPT_NOT_FOUND);
        }

        List<ConceptQuestion> questions = quizRepository.findQuestionsOfConcept(userId, conceptId);
        Map<Long, List<StoredOption>> optionsByQuestionId = quizRepository
                .findOptionsOfMyQuestions(userId, questions.stream().map(ConceptQuestion::id).toList())
                .stream()
                .collect(Collectors.groupingBy(StoredOption::questionId));

        return questions.stream()
                .map(question -> new ConceptQuestionDetail(
                        question, optionsByQuestionId.getOrDefault(question.id(), List.of())))
                .toList();
    }
}
