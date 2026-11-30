package com.woozoo.quiz.concept.persistence;

import com.woozoo.quiz.TestHashes;
import com.woozoo.quiz.TestcontainersConfiguration;
import com.woozoo.quiz.auth.domain.NewUser;
import com.woozoo.quiz.auth.persistence.UserRepository;
import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.material.domain.FileType;
import com.woozoo.quiz.material.domain.NewMaterial;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class UserConceptRepositoryTest {

    @Autowired
    UserConceptRepository userConceptRepository;
    @Autowired
    MaterialConceptRepository materialConceptRepository;
    @Autowired
    UserRepository userRepository;
    @Autowired
    MaterialRepository materialRepository;
    @Autowired
    JdbcClient jdbcClient;

    long userId;
    long materialId;

    @BeforeEach
    void setup() {
        userId = userRepository.save(new NewUser("user-concept@test.com", "1234", "홍길동"));
        materialId = materialRepository.save(new NewMaterial(userId, "네트워크 5강", "05.pdf", FileType.PDF, 30, TestHashes.unique()));
    }

    @Test
    void 이어진_자료_개념의_태그를_돌려준다() {
        long conceptId = materialConceptRepository.save(materialId, "TCP", "설명",
                List.of(ConceptTag.RULE, ConceptTag.CONTRAST));
        long userConceptId = userConceptRepository.createMappedUserConcept(conceptId, userId);

        assertThat(userConceptRepository.findTags(userConceptId))
                .containsExactlyInAnyOrder(ConceptTag.RULE, ConceptTag.CONTRAST);
    }

    // 여러 자료의 같은 개념이 한 대표 개념에 묶이면, 태그는 겹치지 않게 합친다
    @Test
    void 여러_자료_개념의_태그를_겹치지_않게_합친다() {
        long first = materialConceptRepository.save(materialId, "TCP", "설명", List.of(ConceptTag.RULE, ConceptTag.CONTRAST));
        long second = materialConceptRepository.save(materialId, "TCP 다시", "설명", List.of(ConceptTag.RULE, ConceptTag.CONDITION));
        long userConceptId = userConceptRepository.createMappedUserConcept(first, userId);
        jdbcClient.sql("INSERT INTO concept_mapping (material_concept_id, user_concept_id) VALUES (:conceptId, :userConceptId)")
                .param("conceptId", second)
                .param("userConceptId", userConceptId)
                .update();

        assertThat(userConceptRepository.findTags(userConceptId))
                .containsExactlyInAnyOrder(ConceptTag.RULE, ConceptTag.CONTRAST, ConceptTag.CONDITION);
    }

    // 재료가 없는 개념은 빈 배열로 저장돼, 펼칠 태그가 없다
    @Test
    void 태그가_빈_개념이면_빈_목록이다() {
        long conceptId = materialConceptRepository.save(materialId, "금속결합", "설명", List.of());
        long userConceptId = userConceptRepository.createMappedUserConcept(conceptId, userId);

        assertThat(userConceptRepository.findTags(userConceptId)).isEmpty();
    }
}
