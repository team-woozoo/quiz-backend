package com.woozoo.quiz.material.web;

import com.woozoo.quiz.material.application.MaterialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@Tag(name = "Material", description = "강의 자료 업로드, 목록, 자료별 학습 기록")
@RestController
@RequestMapping("/materials")
public class MaterialController {

    private final MaterialService materialService;

    public MaterialController(MaterialService materialService) {
        this.materialService = materialService;
    }

    // 추출, 분석, 저장까지 요청 안에서 끝나므로 만들어진 자료 id 를 201 로 돌려준다
    @Operation(operationId = "uploadMaterial", summary = "PDF 업로드",
            description = """
                    PDF 를 올리면 페이지별 글자를 추출하고, AI 가 학습 자료인지 판단해 개념으로 나눈 뒤 함께 저장하고 materialId 를 준다.
                    분석까지 요청 안에서 끝나 보통 10~30초 걸린다. 응답이 올 때까지 업로드 버튼을 막아 두면 같은 파일이 두 번 분석되지 않는다.
                    분석에 실패하거나 학습 자료가 아니면 아무것도 저장하지 않는다.
                    같은 사용자가 같은 파일(바이트가 같은 파일)을 다시 올리면 거부한다. 파일 이름만 바꾼 것도 같은 파일이다.
                    title 을 비우면 확장자를 뺀 파일 이름을 제목으로 쓴다. 파일은 20MB, 글자가 있는 페이지는 100쪽까지다.
                    오류: INVALID_INPUT(400, 파일 없음), INVALID_FILE(400, PDF 가 아님), FILE_TOO_LARGE(413),
                    EXTRACTION_FAILED(422, 글자를 뽑을 수 없는 PDF), TOO_MANY_PAGES(422),
                    NOT_STUDY_MATERIAL(422, 강의 계획서나 공지처럼 학습 내용이 없는 자료),
                    MATERIAL_ALREADY_EXISTS(409, 이미 올린 파일), ANALYSIS_FAILED(502, 분석 실패. 다시 시도할 수 있다),
                    UNAUTHORIZED(401)""")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public UploadMaterialResponse upload(@AuthenticationPrincipal Long userId,
                                         @Valid @ModelAttribute UploadMaterialRequest request) throws IOException {
        return new UploadMaterialResponse(materialService.upload(request.toCommand(userId)));
    }

    // 지울 것이 남지 않아 본문 없이 204 로 답한다
    @Operation(operationId = "deleteMaterial", summary = "자료 삭제",
            description = """
                    내 자료를 지운다. 이 자료로 만든 퀴즈와 문제, 그 문제의 제출 기록과 오답 노트도 함께 지워지고 되돌릴 수 없다.
                    학습 분석(블룸 유형별 정답률, 약한 개념)에서도 이 자료의 문제가 빠진다.
                    고른 개념으로 만든 퀴즈와 오답 노트 복습 기록은 다른 자료의 문제가 남아 있으면 그 문제만 남기고, 남는 문제가 없으면 함께 지운다.
                    이 자료로 퀴즈를 만드는 중이거나 고른 개념으로 퀴즈를 만드는 중이면 거부한다. 생성이 끝난 뒤 다시 시도하면 된다.
                    오류: MATERIAL_NOT_FOUND(404, 없거나 남의 자료), GENERATION_IN_PROGRESS(409, 생성 중), UNAUTHORIZED(401)""")
    @DeleteMapping("/{materialId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Long userId, @PathVariable long materialId) {
        materialService.delete(userId, materialId);
    }
}
