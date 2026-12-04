package com.decisionassistant.common;

import com.decisionassistant.lookup.LookupException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 예외별 HTTP 상태와 ProblemDetail 본문을 Spring MVC의 실제 직렬화 경로로 확인한다. */
class ApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void notFoundIsA404Problem() throws Exception {
        problem(get("/fixture/not-found"), 404, "Resource not found")
                .andExpect(jsonPath("$.detail").value("결정을 찾을 수 없습니다."));
    }

    @Test
    void conflictIsA409Problem() throws Exception {
        problem(get("/fixture/conflict"), 409, "Conflict")
                .andExpect(jsonPath("$.detail").value("다시 불러오세요."));
    }

    @Test
    void optimisticLockFailureHidesEntityDetailsBehindAFixedMessage() throws Exception {
        problem(get("/fixture/stale"), 409, "Conflict")
                .andExpect(jsonPath("$.detail").value("비교 내용이 변경되었습니다. 최신 내용을 다시 불러오세요."))
                .andExpect(content().string(not(containsString("com.decisionassistant"))))
                .andExpect(content().string(not(containsString("fixture-row-id"))));
    }

    @Test
    void invalidDecisionIsA422ProblemWithViolations() throws Exception {
        problem(get("/fixture/invalid-decision"), 422, "Decision is not ready")
                .andExpect(jsonPath("$.detail").value("Decision is not ready"))
                .andExpect(jsonPath("$.violations").value(containsInAnyOrder("옵션이 2개 이상 필요합니다.", "기준이 필요합니다.")));
    }

    @Test
    void lookupFailureKeepsItsStatusAndCode() throws Exception {
        problem(get("/fixture/lookup/429"), 429, "Product search unavailable")
                .andExpect(jsonPath("$.code").value("SEARCH_QUOTA_EXCEEDED"))
                .andExpect(jsonPath("$.detail").value("검색 한도를 초과했습니다."));
        problem(get("/fixture/lookup/503"), 503, "Product search unavailable")
                .andExpect(jsonPath("$.code").value("SEARCH_DISABLED"));
    }

    @Test
    void validationFailureListsFieldMessagesWithoutRejectedValues() throws Exception {
        var result = problem(post("/fixture/validated")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \",\"code\":\"sensitive-rejected-value\"}"),
                400, "Invalid request")
                .andExpect(jsonPath("$.detail").value("Request validation failed"))
                .andExpect(jsonPath("$.violations.length()").value(2))
                .andExpect(jsonPath("$.violations[?(@ =~ /^title: .+/)]").exists())
                .andExpect(jsonPath("$.violations[?(@ =~ /^code: .+/)]").exists());
        result.andExpect(content().string(not(containsString("sensitive-rejected-value"))));
    }

    private ResultActions problem(org.springframework.test.web.servlet.RequestBuilder request, int status, String title)
            throws Exception {
        return mvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.title").value(title))
                .andExpect(jsonPath("$.type").value("https://decision-assistant.local/problems/" + status));
    }

    record ValidatedRequest(@NotBlank String title, @Size(max = 5) String code) {
    }

    @RestController
    static class ThrowingController {
        @GetMapping("/fixture/not-found")
        void notFound() {
            throw new NotFoundException("결정을 찾을 수 없습니다.");
        }

        @GetMapping("/fixture/conflict")
        void conflict() {
            throw new ConflictException("다시 불러오세요.");
        }

        @GetMapping("/fixture/stale")
        void stale() {
            throw new ObjectOptimisticLockingFailureException("com.decisionassistant.decision.Decision", "fixture-row-id");
        }

        @GetMapping("/fixture/invalid-decision")
        void invalidDecision() {
            throw new InvalidDecisionException(List.of("옵션이 2개 이상 필요합니다.", "기준이 필요합니다."));
        }

        @GetMapping("/fixture/lookup/{status}")
        void lookup(@PathVariable int status) {
            if (status == 429) {
                throw new LookupException(429, "SEARCH_QUOTA_EXCEEDED", "검색 한도를 초과했습니다.");
            }
            throw new LookupException(status, "SEARCH_DISABLED", "검색을 사용할 수 없습니다.");
        }

        @PostMapping("/fixture/validated")
        void validated(@Valid @RequestBody ValidatedRequest request) {
        }
    }
}
