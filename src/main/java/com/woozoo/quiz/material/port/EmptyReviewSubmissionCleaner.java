package com.woozoo.quiz.material.port;

// 자료를 지운 뒤 답이 남지 않은 복습 제출을 지운다. 제출은 learning 패키지가 맡아 그쪽에서 구현한다
public interface EmptyReviewSubmissionCleaner {

    int deleteEmptyReviewSubmissions(long userId);
}
